/**
 * app-settings-general.js — 通用设置模块
 *
 * 依赖：layui.js（jQuery）
 */
(function () {
    'use strict';

    function showToast(msg, type) {
        if (typeof window.showToast === 'function') { window.showToast(msg, type); return; }
        if (typeof layer !== 'undefined' && layer.msg) {
            layer.msg(msg, { icon: type === 'error' ? 2 : 1, time: 2500, offset: '120px' });
        } else {
            alert(msg);
        }
    }

    // 解析带千位分隔符的数字（支持 _ 和 , 以及 k/m 后缀）
    function parseNumStr(s) {
        if (!s) return null;
        var raw = s.trim().replace(/[, _]/g, '');
        var matchK = raw.match(/^(\d+\.?\d*)k$/i);
        var matchM = raw.match(/^(\d+\.?\d*)m$/i);
        var n;
        if (matchK) {
            n = Math.round(parseFloat(matchK[1]) * 1000);
        } else if (matchM) {
            n = Math.round(parseFloat(matchM[1]) * 1000000);
        } else {
            n = parseInt(raw, 10);
        }
        return isNaN(n) ? null : n;
    }

    // 将数字格式化为千位分隔（用下划线，与 placeholder 一致），大于等于 1000 优先显示 xk 格式
    function formatNum(n) {
        if (n == null || n === '') return '';
        if (n >= 1000000 && n % 1000000 === 0) {
            return (n / 1000000) + 'm';
        } else if (n >= 1000) {
            return n % 1000 === 0 ? (n / 1000) + 'k' : (n / 1000).toFixed(1).replace(/\.0$/, '') + 'k';
        }
        return String(n).replace(/\B(?=(\d{3})+(?!\d))/g, '_');
    }

    /* ===== 字体设置 ===== */

    // 预设字族。分两组：界面字体（sans）与代码字体（mono）。
    // 顺序按“命中率 + 常用度”排：本机装了的排前面用户更容易看到效果。
    var FONT_PRESETS = {
        sans: [
            'PingFang SC', 'Microsoft YaHei', 'Noto Sans SC', 'Source Han Sans SC',
            'HarmonyOS Sans SC', 'Hiragino Sans GB', 'Segoe UI', 'Helvetica Neue',
            'Inter', 'Roboto', 'system-ui'
        ],
        mono: [
            'JetBrains Mono', 'Fira Code', 'Cascadia Code', 'Menlo', 'Consolas',
            'Source Code Pro', 'IBM Plex Mono', 'Sarasa Mono SC', 'Maple Mono', 'ui-monospace'
        ]
    };

    // 字体是否已安装：document.fonts.check 对系统字体判定不完全可靠，
    // 拿不到结论时按“已安装”处理（宁可不标记，也不误标为缺失）。
    function fontInstalled(name) {
        if (!document.fonts || typeof document.fonts.check !== 'function') return true;
        try {
            return document.fonts.check('12px "' + name + '"');
        } catch (e) {
            return true;
        }
    }

    // 字族输入框为自研 combobox（input + 下拉面板，结构同 .locale-selector）：预设可选、也可自行输入。
    // 空值 = 用 theme.css 的默认字体栈（由 placeholder 与下拉首项提示）。
    function setFontFamilyInput($el, value) {
        if (!$el.length) return;
        $el.val(value || '');
        markFontFamilyValid($el);
    }

    /* ---- 字体下拉面板 ---- */

    function fontSelectorOf($el) {
        return $el.closest('.font-selector');
    }

    // 渲染下拉项。keyword 非空时按子串过滤（大小写不敏感）。
    function renderFontDropdown($sel, keyword) {
        var $dropdown = $sel.find('.font-selector-dropdown');
        if (!$dropdown.length) return;
        var type = $sel.data('font-type') === 'mono' ? 'mono' : 'sans';
        var current = ($sel.find('.font-selector-input').val() || '').trim();
        var kw = (keyword || '').trim().toLowerCase();
        var list = FONT_PRESETS[type].filter(function (name) {
            return !kw || name.toLowerCase().indexOf(kw) >= 0;
        });

        $dropdown.empty();

        // 首项：清空 = 回到默认字体栈（combobox 没有空 option 可用，这里补上入口）
        var defaultLabel = window.I18n ? window.I18n.t('general.ui.fontPlaceholder') : '系统默认';
        $dropdown.append(
            $('<div>').addClass('font-selector-item is-default')
                .attr({ role: 'option', 'data-value': '' })
                .toggleClass('active', !current)
                .text(defaultLabel)
        );

        if (!list.length) {
            $dropdown.append(
                $('<div>').addClass('font-selector-empty')
                    .text(window.I18n ? window.I18n.t('general.ui.fontNoMatch') : '无匹配字体')
            );
            return;
        }

        list.forEach(function (name) {
            var $item = $('<div>').addClass('font-selector-item')
                .attr({ role: 'option', 'data-value': name })
                .toggleClass('active', name === current)
                // 用字体自身渲染：装了就能直接看出字形
                .css('font-family', '"' + name + '", var(--font-' + (type === 'mono' ? 'mono' : 'sans') + '-fallback)')
                .text(name);
            if (!fontInstalled(name)) {
                $item.append(
                    $('<span>').addClass('font-selector-item-preview')
                        .css('font-family', 'var(--font-sans)')
                        .text(window.I18n ? window.I18n.t('general.ui.fontNotInstalled') : '未安装')
                );
            }
            $dropdown.append($item);
        });
    }

    function openFontDropdown($sel, keyword) {
        if (!$sel.length) return;
        // 同一时刻只开一个
        $('.font-selector.open').not($sel).each(function () { closeFontDropdown($(this)); });
        renderFontDropdown($sel, keyword);
        $sel.addClass('open');
        $sel.find('.font-selector-input').attr('aria-expanded', 'true');
    }

    function closeFontDropdown($sel) {
        if (!$sel || !$sel.length) return;
        $sel.removeClass('open');
        $sel.find('.font-selector-item').removeClass('hover');
        $sel.find('.font-selector-input').attr('aria-expanded', 'false');
    }

    function closeAllFontDropdowns() {
        $('.font-selector.open').each(function () { closeFontDropdown($(this)); });
    }

    // 键盘高亮项在面板内滚动可见
    function moveFontHover($sel, delta) {
        var $items = $sel.find('.font-selector-item');
        if (!$items.length) return;
        var idx = $items.index($sel.find('.font-selector-item.hover'));
        idx = idx < 0 ? (delta > 0 ? 0 : $items.length - 1) : idx + delta;
        if (idx < 0) idx = $items.length - 1;
        if (idx >= $items.length) idx = 0;
        $items.removeClass('hover');
        var $target = $items.eq(idx).addClass('hover');
        var el = $target[0];
        if (el && el.scrollIntoView) el.scrollIntoView({ block: 'nearest' });
    }

    function commitFontValue($sel, value) {
        var $input = $sel.find('.font-selector-input');
        setFontFamilyInput($input, value);
        closeFontDropdown($sel);
        previewFont();
    }

    // 无效输入给可见反馈：过去是静默变空，用户不知道自己输错了
    function markFontFamilyValid($el) {
        if (!$el.length) return true;
        var ok = typeof window.isValidFontFamily !== 'function'
            || window.isValidFontFamily($el.val());
        $el.toggleClass('input-invalid', !ok);
        return ok;
    }

    function currentFontScale() {
        var v = parseInt($('#generalUiFontScale').val(), 10);
        return isNaN(v) ? 1 : v / 100;
    }

    // 同步读数与滑块已选段填充比（--range-fill 供 settings.css 的轨道渐变使用）
    function updateFontScaleLabel() {
        var $range = $('#generalUiFontScale');
        var pct = Math.round(currentFontScale() * 100);
        $('#generalUiFontScaleValue').text(pct + '%');
        if (!$range.length) return;
        var min = parseInt($range.attr('min'), 10);
        var max = parseInt($range.attr('max'), 10);
        if (isNaN(min)) min = 85;
        if (isNaN(max)) max = 150;
        var ratio = max > min ? (pct - min) / (max - min) : 0;
        ratio = Math.max(0, Math.min(1, ratio));
        $range[0].style.setProperty('--range-fill', (ratio * 100).toFixed(2) + '%');
    }

    // 已持久化的字体基线（服务端值）。预览未保存时用它回滚。
    // app-ui.js 首屏校准也会写 window.savedFontBaseline，作为本面板 GET 未返回时的兜底。
    var savedFont = null;

    function fontBaseline() {
        return savedFont || window.savedFontBaseline || null;
    }

    function setFontBaseline(f) {
        savedFont = f;
        window.savedFontBaseline = f;
        window._fontPreviewDirty = false;
    }

    function readFontForm() {
        return {
            family: ($('#generalUiFontFamily').val() || '').trim(),
            mono: ($('#generalUiFontMono').val() || '').trim(),
            scale: currentFontScale()
        };
    }

    // 即时应用（仅运行时预览，持久化由保存按钮完成）
    // 置 dirty 标记：避免首屏那次异步校准把用户正在看的预览覆盖掉
    function previewFont() {
        if (typeof window.applyFont !== 'function') return;
        window._fontPreviewDirty = true;
        window.applyFont(readFontForm());
    }

    // 放弃未保存的预览，恢复到基线（关闭设置面板时调用）
    function revertFont() {
        var base = fontBaseline();
        if (!base || typeof window.applyFont !== 'function') return;
        window._fontPreviewDirty = false;
        window.applyFont(base);
        setFontFamilyInput($('#generalUiFontFamily'), base.family);
        setFontFamilyInput($('#generalUiFontMono'), base.mono);
        $('#generalUiFontScale').val(Math.round(base.scale * 100));
        updateFontScaleLabel();
    }

    /* ---- 字体 combobox 事件（委托绑定：设置面板是后插入的 DOM）---- */

    // 手打：即时预览 + 按关键字过滤下拉
    $(document).on('input', '.font-selector-input', function () {
        var $input = $(this);
        markFontFamilyValid($input);
        openFontDropdown(fontSelectorOf($input), $input.val());
        previewFont();
    });

    // change 兜住非 input 触发的赋值路径（如浏览器自动填充）
    $(document).on('change', '.font-selector-input', function () {
        markFontFamilyValid($(this));
        previewFont();
    });

    // 点输入框：展开全部预设（不按当前值过滤，方便换字体）
    $(document).on('focus click', '.font-selector-input', function (e) {
        e.stopPropagation();
        var $sel = fontSelectorOf($(this));
        if (!$sel.hasClass('open')) openFontDropdown($sel, '');
    });

    // 点箭头：开合切换
    $(document).on('click', '.font-selector-toggle', function (e) {
        e.stopPropagation();
        e.preventDefault();
        var $sel = fontSelectorOf($(this));
        if ($sel.hasClass('open')) {
            closeFontDropdown($sel);
        } else {
            openFontDropdown($sel, '');
            $sel.find('.font-selector-input').focus();
        }
    });

    // 选中下拉项（首项 data-value="" 即回到默认字体栈）
    $(document).on('click', '.font-selector-item', function (e) {
        e.stopPropagation();
        var $item = $(this);
        commitFontValue(fontSelectorOf($item), $item.attr('data-value') || '');
    });

    // 键盘：上下移动高亮、回车选中、Esc 关闭
    $(document).on('keydown', '.font-selector-input', function (e) {
        var $sel = fontSelectorOf($(this));
        var open = $sel.hasClass('open');
        if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
            e.preventDefault();
            if (!open) { openFontDropdown($sel, ''); return; }
            moveFontHover($sel, e.key === 'ArrowDown' ? 1 : -1);
        } else if (e.key === 'Enter') {
            var $hover = $sel.find('.font-selector-item.hover');
            if (open && $hover.length) {
                e.preventDefault();
                commitFontValue($sel, $hover.attr('data-value') || '');
            } else {
                closeFontDropdown($sel);
            }
        } else if (e.key === 'Escape') {
            if (open) { e.stopPropagation(); closeFontDropdown($sel); }
        }
    });

    // 点面板外关闭（不吞事件，避免影响设置面板其它交互）
    $(document).on('click', function () { closeAllFontDropdowns(); });
    $(document).on('input change', '#generalUiFontScale', function () {
        updateFontScaleLabel();
        previewFont();
    });
    $(document).on('click', '#generalUiFontReset', function () {
        setFontFamilyInput($('#generalUiFontFamily'), '');
        setFontFamilyInput($('#generalUiFontMono'), '');
        $('#generalUiFontScale').val(100);
        updateFontScaleLabel();
        previewFont();
    });

    // 历史模式联动：下方说明随所选模式切换；非精简模式按轮次与 token 预算回放，历史窗口不生效，置灰但保留值。
    // 改 data-i18n 而不只改文本，切换界面语言时 I18n.apply 会按当前模式重翻。
    var HISTORY_MODE_HINT_KEYS = {
        '': 'general.conversation.historyModeFinalDesc',
        digest: 'general.conversation.historyModeDigestDesc',
        tiered: 'general.conversation.historyModeTieredDesc',
        full: 'general.conversation.historyModeFullDesc'
    };

    function setI18nText($el, key) {
        $el.attr('data-i18n', key);
        if (window.I18n) $el.text(window.I18n.t(key));
    }

    function updateHistoryModeUI() {
        var mode = $('#generalHistoryMode').val() || '';
        var finalMode = mode === '';
        setI18nText($('#generalHistoryModeHint'), HISTORY_MODE_HINT_KEYS[mode] || HISTORY_MODE_HINT_KEYS['']);
        setI18nText($('#generalConversationDesc'),
            finalMode ? 'general.conversation.desc' : 'general.conversation.descNonFinal');
        $('#generalSessionWindowSize').prop('disabled', !finalMode);
    }

    $(document).on('change', '#generalHistoryMode', updateHistoryModeUI);

    // 通用表单是否已从服务端回填过（外观页复用同一份表单，未回填就提交会清空配置）
    var generalLoaded = false;

    // ===== 文件显示（显示隐藏项 + 内置排除清单 + 自定义追加） =====
    // 内置清单来自服务端（不落盘），勾选 = 排除；未勾选项进 filerAllowDirs；固定排除项（版本库目录）置灰
    var filerBuiltinNames = [];
    var filerLockedNames = {};

    /** 逗号分隔字符串 → 去空白、去空串、去重 */
    function splitNames(text) {
        if (!text) return [];
        var seen = {};
        var list = [];
        String(text).split(/[,，]/).forEach(function (raw) {
            var name = String(raw).trim();
            if (!name || seen[name]) return;
            seen[name] = true;
            list.push(name);
        });
        return list;
    }

    /** 渲染内置排除清单：默认全部勾选，allowDirs 里的名字不勾选 */
    function renderFilerBuiltinList(allowDirs) {
        var box = $('#generalFilerBuiltinList');
        if (!box.length) return;
        var released = {};
        (allowDirs || []).forEach(function (n) { released[n] = true; });
        var html = filerBuiltinNames.map(function (name) {
            var locked = !!filerLockedNames[name];
            var checked = (locked || !released[name]) ? ' checked' : '';
            var disabled = locked ? ' disabled' : '';
            return '<label class="general-filer-item' + (locked ? ' is-locked' : '') + '">'
                + '<input type="checkbox" data-name="' + name.replace(/"/g, '&quot;') + '"' + checked + disabled + '/>'
                + '<span>' + name + '</span>'
                + '</label>';
        }).join('');
        box.html(html);
    }

    /** 收集未勾选的内置项（= 放行清单） */
    function collectFilerAllowDirs() {
        var list = [];
        $('#generalFilerBuiltinList input[type=checkbox]').each(function () {
            if (!$(this).is(':checked') && !$(this).is(':disabled')) {
                list.push($(this).attr('data-name'));
            }
        });
        return list;
    }

    function loadGeneralSettings() {
        // 内置清单必须先到，否则回填时无法渲染勾选框（两者并行发出，回填时等两个都齐）
        var pBuiltin = $.get('/web/settings/general/filer-builtin', function (resp) {
            if (resp.code === 200 && resp.data && Array.isArray(resp.data.names)) {
                filerBuiltinNames = resp.data.names;
                filerLockedNames = {};
                (resp.data.locked || []).forEach(function (n) { filerLockedNames[n] = true; });
            }
        }).fail(function () { console.error('[Settings] Failed to load filer builtin dirs'); });

        var p1 = $.when(pBuiltin).then(function () {
            return $.get('/web/settings/general', function (resp) {
            if (resp.code === 200 && resp.data) {
                generalLoaded = true;
                var d = resp.data;
                $('#generalSessionWindowSize').val(d.sessionWindowSize != null ? formatNum(d.sessionWindowSize) : '');
                // 历史模式：下拉里「精简」选项值为空；不在选项里的值（simple、旧的 final 或任何无法识别的值）都显示为精简，与后端 HistoryMode.of 口径一致
                var historyMode = d.historyMode || '';
                $('#generalHistoryMode').val(Object.prototype.hasOwnProperty.call(HISTORY_MODE_HINT_KEYS, historyMode) ? historyMode : '');
                updateHistoryModeUI();
                $('#generalCompressionPct').val(d.compressionThresholdPercent != null ? formatNum(d.compressionThresholdPercent) : '');
                $('#generalSandboxMode').prop('checked', !!d.sandboxMode);
                $('#generalSandboxAllowUserHome').prop('checked', d.sandboxAllowUserHome !== false);
                $('#generalSandboxSystemRestrict').prop('checked', !!d.sandboxSystemRestrict);
                $('#generalApiRetries').val(d.apiRetries != null ? formatNum(d.apiRetries) : '');
                $('#generalMcpRetries').val(d.mcpRetries != null ? formatNum(d.mcpRetries) : '');
                $('#generalModelRetries').val(d.modelRetries != null ? formatNum(d.modelRetries) : '');
                $('#generalMemoryEnabled').prop('checked', d.memoryEnabled !== false);
                $('#generalMemoryExtractEnabled').prop('checked', !!d.memoryExtractEnabled);
                $('#generalOpenApiEnabled').prop('checked', d.openApiEnabled !== false);
                $('#generalBashAsyncEnabled').prop('checked', d.bashAsyncEnabled !== false);
                $('#generalTaskAsyncEnabled').prop('checked', d.taskAsyncEnabled !== false);
                $('#generalSkillDiscoveryEnabled').prop('checked', d.skillDiscoveryEnabled !== false);
                // 供输入框技能选择器判断「未选择」的含义（不限制 / 不提供技能）
                window.skillDiscoveryEnabled = d.skillDiscoveryEnabled !== false;
                document.dispatchEvent(new Event('soloncode:skill-auto-discovery'));
                $('#generalLoopEnabled').prop('checked', d.loopsEnabled !== false);
                $('#generalCliPrintSimplified').prop('checked', d.cliPrintSimplified !== false);
                window.cliPrintSimplified = d.cliPrintSimplified !== false;

                // 思考 / 推理档位（新建对话默认，随「模型默认」块）
                $('#generalDefaultThinkingMode').val(d.defaultThinkingMode || '');
                $('#generalDefaultReasoningEffort').val(d.defaultReasoningEffort || '');

                // 模型默认（上下文长度 / 子代理并发数）
                $('#generalModelDefaultContextLength').val(d.modelDefaultContextLength > 0 ? formatNum(d.modelDefaultContextLength) : '');
                // 并发数是小整数（引擎上界 10），不做 k/m 缩略，否则 5000 会被显示成 5k
                $('#generalModelDefaultConcurrency').val(d.modelDefaultConcurrency > 0 ? String(d.modelDefaultConcurrency) : '');

                // 文件显示：内置清单勾选（allowDirs 是“取消勾选”的那部分）+ 自定义追加
                var allowDirs = Array.isArray(d.filerAllowDirs) ? d.filerAllowDirs : [];
                var extraDirs = Array.isArray(d.filerExtraDirs) ? d.filerExtraDirs : [];
                renderFilerBuiltinList(allowDirs);
                $('#generalFilerExtraDirs').val(extraDirs.join(', '));
                $('#generalFilerRespectGitignore').prop('checked', d.filerRespectGitignore !== false);

                // 日志（「日志与诊断」页，只从通用配置里读；保存走自己的接口）
                fillLogForm(d);

                // HTTP 代理
                $('#generalProxyHost').val(d.proxyHost || '');
                $('#generalProxyPort').val(d.proxyPort != null && d.proxyPort > 0 ? d.proxyPort : '');
                $('#generalNoProxy').val(d.noProxy || '');

                // 字体：基线取服务端值（不经表单，避免与用户正在进行的预览互相污染）
                var serverFont = {
                    family: d.uiFontFamily || '',
                    mono: d.uiFontMono || '',
                    scale: d.uiFontScale != null ? d.uiFontScale : 1
                };
                var dirty = !!window._fontPreviewDirty;
                setFontBaseline(serverFont);
                // 用户已在预览：保留其表单与预览效果，只更新基线；否则按服务端值回填 + 校准
                // （localStorage 可能是上次未保存的预览残留）
                if (dirty) {
                    window._fontPreviewDirty = true;
                } else {
                    setFontFamilyInput($('#generalUiFontFamily'), serverFont.family);
                    setFontFamilyInput($('#generalUiFontMono'), serverFont.mono);
                    $('#generalUiFontScale').val(Math.round(serverFont.scale * 100));
                    updateFontScaleLabel();
                    if (typeof window.applyFont === 'function') window.applyFont(serverFont);
                }
            }
        }).fail(function () { console.error('[Settings] Failed to load general settings'); });
        });

        // 加载 Loop Goal 配置
        var p2 = $.get('/web/settings/loop', function (resp) {
            if (resp.code === 200 && resp.data) {
                var d = resp.data;
                $('#generalLoopDefaultMaxTokens').val(d.defaultMaxTokens != null && d.defaultMaxTokens > 0 ? formatNum(d.defaultMaxTokens) : '');
                $('#generalLoopDefaultMaxDuration').val(d.defaultMaxDurationMinutes != null && d.defaultMaxDurationMinutes > 0 ? d.defaultMaxDurationMinutes : '');
                $('#generalLoopStagnationThreshold').val(d.stagnationThreshold != null ? d.stagnationThreshold : '');
                $('#generalLoopMaxConsecutiveErrors').val(d.maxConsecutiveErrors != null ? d.maxConsecutiveErrors : '');
                $('#generalLoopBudgetWarningPercent').val(d.budgetWarningPercent != null ? d.budgetWarningPercent : '');
                $('#generalLoopBudgetCriticalPercent').val(d.budgetCriticalPercent != null ? d.budgetCriticalPercent : '');
                $('#generalLoopValidatorEnabled').prop('checked', d.validatorEnabled !== false);
            }
        }).fail(function () { console.error('[Settings] Failed to load loop settings'); });

        return $.when(p1, p2);
    }

    // 皮肤切换由 app-settings-skin.js 统一处理（含服务端 activeSkin 持久化）

    function fillLogForm(d) {
        $('#generalLogLevel').val(d.logLevel ? String(d.logLevel).toUpperCase() : '');
        $('#generalLogFileMaxSize').val(d.logFileMaxSize || '');
        $('#generalLogMaxHistory').val(d.logMaxHistory != null ? d.logMaxHistory : '');
    }

    // 通用页与外观页共用同一个保存体（字体/缩放/简化工具调用展示都在 /web/settings/general 里）；
    // 日志字段不在这里，由 saveLogSettings 单独保存
    function saveGeneralSettings($generalSaveBtn) {

        // 模型默认-并发数：必须是正整数（引擎上界见 TaskTalent.MAX_CONCURRENCY）
        var concRaw = $('#generalModelDefaultConcurrency').val().trim();
        if (concRaw && !/^\d+$/.test(concRaw)) {
            showToast(I18n.t('general.modelDefaults.concurrencyInvalid'), 'error');
            return;
        }
        // 提取用模型（memoryExtractModel）与后台任务连续自动唤醒上限（taskMaxConsecutiveWakes）不在设置页：
        // 保存体里不带这两个键，服务端按键绑定，用户在 settings.json 里手配的值保留不动
        var bodyObj = {
            sessionWindowSize: parseNumStr($('#generalSessionWindowSize').val().trim()),
            historyMode: $('#generalHistoryMode').val() || null,
            compressionThresholdPercent: parseNumStr($('#generalCompressionPct').val().trim()),
            apiRetries: parseNumStr($('#generalApiRetries').val().trim()),
            mcpRetries: parseNumStr($('#generalMcpRetries').val().trim()),
            modelRetries: parseNumStr($('#generalModelRetries').val().trim()),
            memoryEnabled: $('#generalMemoryEnabled').is(':checked'),
            memoryExtractEnabled: $('#generalMemoryExtractEnabled').is(':checked'),
            openApiEnabled: $('#generalOpenApiEnabled').is(':checked'),
            bashAsyncEnabled: $('#generalBashAsyncEnabled').is(':checked'),
            taskAsyncEnabled: $('#generalTaskAsyncEnabled').is(':checked'),
            skillDiscoveryEnabled: $('#generalSkillDiscoveryEnabled').is(':checked'),
            loopsEnabled: $('#generalLoopEnabled').is(':checked'),
            cliPrintSimplified: $('#generalCliPrintSimplified').is(':checked'),
            proxyHost: $('#generalProxyHost').val().trim() || null,
            proxyPort: parseInt($('#generalProxyPort').val().trim(), 10) || 0,
            noProxy: $('#generalNoProxy').val().trim() || null,
            uiFontFamily: ($('#generalUiFontFamily').val() || '').trim() || null,
            uiFontMono: ($('#generalUiFontMono').val() || '').trim() || null,
            uiFontScale: currentFontScale(),
            defaultThinkingMode: $('#generalDefaultThinkingMode').val() || null,
            defaultReasoningEffort: $('#generalDefaultReasoningEffort').val() || null,
            modelDefaultContextLength: parseNumStr($('#generalModelDefaultContextLength').val().trim()) || 0,
            modelDefaultConcurrency: parseNumStr($('#generalModelDefaultConcurrency').val().trim()) || 0,
        };

        $generalSaveBtn.prop('disabled', true);

        // 收集所有保存请求的 promise
        var promises = [];

        // 1. 保存通用设置（用 .then() 过滤 resp.code）
        promises.push(
            $.ajax({ url: '/web/settings/general/save', method: 'POST', data: JSON.stringify(bodyObj), contentType: 'application/json', dataType: 'json' })
                .then(function (resp) {
                    if (resp.code !== 200) {
                        return $.Deferred().reject(resp.message || I18n.t('toast.unknownError')).promise();
                    }
                    window.cliPrintSimplified = bodyObj.cliPrintSimplified;
                    window.skillDiscoveryEnabled = bodyObj.skillDiscoveryEnabled;
                    document.dispatchEvent(new Event('soloncode:skill-auto-discovery'));
                    setFontBaseline(readFontForm());
                    // 新建对话默认改了：重拉 _default 槽位，让输入框的思考/推理 pill 无需刷页就跟上
                    if (typeof loadModels === 'function') {
                        loadModels(null);
                    }
                    return resp;
                })
        );

        // 2. 同步保存 Loop Goal 配置
        var loopObj = {
            defaultMaxTokens: parseNumStr($('#generalLoopDefaultMaxTokens').val().trim()) || 0,
            defaultMaxDurationMinutes: parseNumStr($('#generalLoopDefaultMaxDuration').val().trim()) || 0,
            stagnationThreshold: parseNumStr($('#generalLoopStagnationThreshold').val().trim()),
            maxConsecutiveErrors: parseNumStr($('#generalLoopMaxConsecutiveErrors').val().trim()),
            budgetWarningPercent: parseNumStr($('#generalLoopBudgetWarningPercent').val().trim()),
            budgetCriticalPercent: parseNumStr($('#generalLoopBudgetCriticalPercent').val().trim()),
            validatorEnabled: $('#generalLoopValidatorEnabled').is(':checked')
        };
        promises.push(
            $.ajax({ url: '/web/settings/loop/save', method: 'POST', data: JSON.stringify(loopObj), contentType: 'application/json', dataType: 'json' })
                .then(function (resp) {
                    if (resp.code !== 200) {
                        return $.Deferred().reject(resp.message || I18n.t('toast.unknownError')).promise();
                    }
                    return resp;
                })
        );

        // 统一处理所有请求的结果
        $.when.apply($, promises)
            .done(function () { showToast(window.I18n ? window.I18n.t('toast.saveSuccess') : '\u4fdd\u5b58\u6210\u529f'); })
            .fail(function () { showToast(window.I18n ? window.I18n.t('toast.saveFailed') : '\u4fdd\u5b58\u5931\u8d25', 'error'); })
            .always(function () { $generalSaveBtn.prop('disabled', false); });
    }

    // 「日志与诊断」保存：只提交三个日志字段到局部更新接口，不动通用设置的其它字段
    function saveLogSettings($btn) {
        var level = ($('#generalLogLevel').val() || '').trim();
        var fileMaxSize = $('#generalLogFileMaxSize').val().trim();
        var maxHistory = $('#generalLogMaxHistory').val().trim();

        // 空 = 默认；大小如 10MB / 512KB / 1GB（整数，同 logback FileSize）；天数是正整数（服务端会再校验一次）
        if (fileMaxSize && !/^\d+\s*(kb|mb|gb)?$/i.test(fileMaxSize)) {
            showToast(I18n.t('general.logging.fileMaxSizeInvalid'), 'error');
            return;
        }
        if (maxHistory && !/^[1-9]\d{0,4}$/.test(maxHistory)) {
            showToast(I18n.t('general.logging.maxHistoryInvalid'), 'error');
            return;
        }

        var body = {
            logLevel: level || null,
            logFileMaxSize: fileMaxSize || null,
            logMaxHistory: maxHistory || null
        };

        $btn.prop('disabled', true);
        $.ajax({ url: '/web/settings/logs/save', method: 'POST', data: JSON.stringify(body), contentType: 'application/json', dataType: 'json' })
            .done(function (resp) {
                if (resp.code !== 200) {
                    showToast(resp.message || I18n.t('toast.saveFailed'), 'error');
                    return;
                }
                // 回填服务端归一后的值（留空的项会显示实际生效的默认值）
                if (resp.data) fillLogForm(resp.data);
                showToast(I18n.t('toast.saveSuccess'));
            })
            .fail(function () { showToast(I18n.t('toast.saveFailed'), 'error'); })
            .always(function () { $btn.prop('disabled', false); });
    }

    $(document).on('click', '#logsSaveBtn', function () {
        var $btn = $(this);
        if ($btn.prop('disabled')) return;
        // 表单尚未从服务端回填就提交会把日志配置重置为默认，先补一次 load
        if (!generalLoaded) {
            $btn.prop('disabled', true);
            loadGeneralSettings().always(function () {
                $btn.prop('disabled', false);
                saveLogSettings($btn);
            });
            return;
        }
        saveLogSettings($btn);
    });

    $(document).on('click', '#securitySaveBtn', function () {
        var $btn = $(this);
        if ($btn.prop('disabled')) return;
        if (!generalLoaded) {
            $btn.prop('disabled', true);
            loadGeneralSettings().always(function () { $btn.prop('disabled', false); saveSecuritySettings($btn); });
            return;
        }
        saveSecuritySettings($btn);
    });

    function saveSecuritySettings($btn) {
        var body = {
            sandboxMode: $('#generalSandboxMode').is(':checked'),
            sandboxAllowUserHome: $('#generalSandboxAllowUserHome').is(':checked'),
            sandboxSystemRestrict: $('#generalSandboxSystemRestrict').is(':checked'),
            filerAllowDirs: collectFilerAllowDirs(),
            filerExtraDirs: splitNames($('#generalFilerExtraDirs').val()),
            filerRespectGitignore: $('#generalFilerRespectGitignore').is(':checked')
        };
        $btn.prop('disabled', true);
        var requests = [$.ajax({ url: '/web/settings/general/save', method: 'POST', data: JSON.stringify(body), contentType: 'application/json', dataType: 'json' }).then(function (resp) {
            if (!resp || resp.code !== 200) return $.Deferred().reject((resp && resp.message) || I18n.t('toast.unknownError')).promise();
            return resp;
        })];
        if (window._settingsPermission && typeof window._settingsPermission.save === 'function') requests.push(window._settingsPermission.save());
        $.when.apply($, requests).done(function () { showToast(I18n.t('toast.saveSuccess')); }).fail(function () { showToast(I18n.t('toast.saveFailed'), 'error'); }).always(function () { $btn.prop('disabled', false); });
    }

    $(document).on('click', '#generalSaveBtn, #appearanceSaveBtn', function () {
        var $btn = $(this);
        if ($btn.prop('disabled')) return;
        // 外观页可能先于通用页打开：表单尚未从服务端回填就提交会把配置清空，先补一次 load
        if (!generalLoaded) {
            $btn.prop('disabled', true);
            loadGeneralSettings().always(function () { saveGeneralSettings($btn); });
            return;
        }
        saveGeneralSettings($btn);
    });

    // 日志目录路径（「日志与诊断」页打开时加载）；取不到时显示 - 并禁用复制
    function loadLogDir() {
        var $path = $('#logDirPath');
        return $.get('/web/settings/logs/dir').done(function (resp) {
            var dir = resp && resp.code === 200 ? (resp.data || '') : '';
            $path.text(dir || '-').attr('title', dir);
            $('#logDirCopyBtn').prop('disabled', !dir);
        }).fail(function () {
            $path.text('-').attr('title', '');
            $('#logDirCopyBtn').prop('disabled', true);
        });
    }

    // 复制日志目录路径：远程访问时「打开」开在服务器上，复制路径才是通用做法
    $(document).on('click', '#logDirCopyBtn', function () {
        var text = $('#logDirPath').attr('title') || '';
        if (!text) return;
        function done() { showToast(I18n.t('msg.copied')); }
        function fallback() {
            var $tmp = $('<textarea>').css({ position: 'fixed', opacity: 0 }).val(text).appendTo('body');
            $tmp[0].select();
            var ok = false;
            try { ok = document.execCommand('copy'); } catch (err) { ok = false; }
            $tmp.remove();
            if (ok) done(); else showToast(I18n.t('msg.copyFailed'), 'error');
        }
        if (navigator.clipboard && navigator.clipboard.writeText) {
            navigator.clipboard.writeText(text).then(done, fallback);
        } else {
            fallback();
        }
    });

        // 打开日志目录（在系统文件管理器中打开）
        $(document).on('click', '#generalLogOpenDirBtn', function () {
            var $btn = $(this).prop('disabled', true);
            $.get('/web/settings/logs/open').done(function (resp) {
                if (resp.code !== 200) {
                    showToast(resp.message || (window.I18n ? window.I18n.t('toast.unknownError') : '打开失败'), 'error');
                }
            }).fail(function () {
                showToast(window.I18n ? window.I18n.t('toast.unknownError') : '打开失败', 'error');
            }).always(function () {
                $btn.prop('disabled', false);
            });
        });

        window._settingsGeneral = {
        load: loadGeneralSettings,
        loadLogDir: loadLogDir,
        revertFont: revertFont
    };
})();
