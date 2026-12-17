/* Application appearance: theme, font and skin selection/application. */
/* Depends on UiState, DOM markup and the content renderer for syntax theme sync. */
function applyHljsTheme(theme) {
    var $lightLink = $('#hljsLightTheme');
    var $darkLink = $('#hljsDarkTheme');
    if (!$lightLink.length || !$darkLink.length) return;
    if (theme === 'dark') {
        $lightLink.prop('disabled', true).prop('media', 'not all');
        $darkLink.prop('disabled', false).prop('media', 'all');
    } else {
        $darkLink.prop('disabled', true).prop('media', 'not all');
        $lightLink.prop('disabled', false).prop('media', 'all');
    }
}
window.applyHljsTheme = applyHljsTheme;

/* ===== Theme =====
 * 真相源在服务端（/web/ui/state，见 js/ui-state.js）：localStorage 只做首屏缓存。
 * 浏览器 localStorage 按 origin（含随机端口）隔离，重启后本地缓存会空，
 * 所以水合完成后要再校准一次，否则主题会停在默认值。
 */
function applyTheme(theme) {
    if (theme !== 'dark') theme = 'light';
    currentTheme = theme;
    window.currentTheme = theme;
    $('body').attr('data-theme', theme);
    updateThemeIcon();
    applyHljsTheme(theme);
    if (typeof mermaid !== 'undefined') {
        __mermaidInited = false;
        initMermaidIfNeeded();
    }
}
window.applyTheme = applyTheme;

var currentTheme = UiState.get('chat-theme', 'light');
window.currentTheme = currentTheme;
$('body').attr('data-theme', currentTheme);

// Apply initial hljs theme (after currentTheme is defined)
applyHljsTheme(currentTheme);

updateThemeIcon();

$(themeBtn).on('click', function() {
    applyTheme(currentTheme === 'light' ? 'dark' : 'light');
    UiState.set('chat-theme', currentTheme);
});

// 服务端状态就绪：按服务端主题校准（本地缓存丢失时靠这一步恢复）
UiState.ready(function () {
    var saved = UiState.get('chat-theme', 'light');
    if (saved !== currentTheme) applyTheme(saved);
});

function updateThemeIcon() {
    $(themeIcon).html(currentTheme === 'light' ? '&#xe6c2;' : '&#xe748;');
    $(themeBtn).prop('title', currentTheme === 'light' ? (window.I18n ? window.I18n.t('header.switchToDark') : '\u5207\u6362\u81f3\u6697\u8272') : (window.I18n ? window.I18n.t('header.switchToLight') : '\u5207\u6362\u81f3\u6d45\u8272'));
}
window.updateThemeIcon = updateThemeIcon;
document.addEventListener('i18n:loaded', updateThemeIcon);
document.addEventListener('i18n:switched', updateThemeIcon);

/* ===== Font (user font family + size scale) =====
 * 优先级：用户显式设置（inline style） > 皮肤 CSS > 主题默认（theme.css :root）
 * 字号不直接写死，统一由 theme.css 的 --fs-* 阶梯 * --font-scale 得出。
 *
 * 落点差异（关键，勿随意调整）：
 * - --font-sans / --font-mono 写在 body：皮肤规则的选择器是 body[data-skin][data-theme]，
 *   写在 body 的 inline style 才能盖过皮肤；写到 html 会被 body 上的皮肤声明反超。
 * - --font-scale 必须写在 html(:root)：自定义属性中的 var() 在“声明它的元素”上完成替换，
 *   --fs-* 声明在 :root，替换时只会读取 html 上的 --font-scale。写在 body 对 --fs-* 完全无效
 *   （皮肤若把 --fs-* 声明在 body 上则又会生效，行为随皮肤翻转）。写在 html 两种情况都正确。
 */
var FONT_SCALE_MIN = 0.85;
var FONT_SCALE_MAX = 1.5;
var FONT_FAMILY_MAX = 200;

/**
 * 字族名过滤：黑名单式。
 * 早期用的是 [\w\u4e00-\u9fa5...] 白名单，只放过拉丁与中日韩汉字，日文假名（ヒラギノ角ゴ）、
 * 韩文谚文（맑은 고딕）、西里尔字母等会被整条丢弃 —— 在 22 语言界面里不可接受。
 * 这里只拦真正能越出声明的字符（; { } ( ) 与注释起止），其余非法写法由 CSS 解析器自行丢弃：
 * setProperty 对自定义属性走解析器，塞不进第二条声明，最坏结果只是这条 font-family 无效。
 */
function sanitizeFontFamily(v) {
    if (!v) return '';
    var s = String(v).trim();
    if (!s) return '';
    if (/[;{}()<>\\]/.test(s)) return '';
    if (s.indexOf('/*') >= 0 || s.indexOf('*/') >= 0) return '';
    return s.slice(0, FONT_FAMILY_MAX);
}
window.sanitizeFontFamily = sanitizeFontFamily;

/**
 * 用户输入是否是浏览器能接受的 font-family 值（供设置面板做可见反馈）。
 * 空值合法（= 用默认栈）。
 */
function isValidFontFamily(v) {
    if (!v) return true;
    var s = sanitizeFontFamily(v);
    if (!s) return false;
    if (typeof CSS === 'undefined' || !CSS.supports) return true;
    return CSS.supports('font-family', s);
}
window.isValidFontFamily = isValidFontFamily;

function clampFontScale(v) {
    var n = parseFloat(v);
    if (isNaN(n)) return 1;
    if (n < FONT_SCALE_MIN) return FONT_SCALE_MIN;
    if (n > FONT_SCALE_MAX) return FONT_SCALE_MAX;
    return Math.round(n * 100) / 100;
}

/**
 * 应用字体设置。opts: { family, mono, scale }
 * 传入空值 / null 表示回退到主题或皮肤定义（移除 inline 覆盖）。
 * opts 中未出现的键保持当前值不变。
 */
function applyFont(opts) {
    opts = opts || {};
    var st = document.body.style;
    var rootSt = document.documentElement.style;

    // 用户字体只做“前插”，尾部始终接 theme.css 的 *-fallback 链：
    // 否则用户选了本机没装的字族（如 Windows 选 PingFang SC）会直接掉到 generic family，
    // 丢掉整条跨平台回退。
    if ('family' in opts) {
        var fam = sanitizeFontFamily(opts.family);
        if (fam) st.setProperty('--font-sans', fam + ', var(--font-sans-fallback)');
        else st.removeProperty('--font-sans');
        window.currentFontFamily = fam;
        localStorage.setItem('chat-font-family', fam);
    }

    if ('mono' in opts) {
        var mono = sanitizeFontFamily(opts.mono);
        if (mono) st.setProperty('--font-mono', mono + ', var(--font-mono-fallback)');
        else st.removeProperty('--font-mono');
        window.currentFontMono = mono;
        localStorage.setItem('chat-font-mono', mono);
    }

    if ('scale' in opts) {
        var scale = clampFontScale(opts.scale);
        // 注意：落在 html 上，--fs-* 阶梯才会跟着变（见上方注释）
        if (scale !== 1) rootSt.setProperty('--font-scale', String(scale));
        else rootSt.removeProperty('--font-scale');
        window.currentFontScale = scale;
        localStorage.setItem('chat-font-scale', String(scale));
    }
}
window.applyFont = applyFont;
window.FONT_SCALE_MIN = FONT_SCALE_MIN;
window.FONT_SCALE_MAX = FONT_SCALE_MAX;

// 启动：先读 localStorage 立即应用（避免字号闪烁），随后由服务端配置校准
applyFont({
    family: localStorage.getItem('chat-font-family') || '',
    mono: localStorage.getItem('chat-font-mono') || '',
    scale: localStorage.getItem('chat-font-scale') || 1
});

/* ===== Skin (static/skin/<name>/skin.css + local zip) ===== */
var BUILTIN_SKINS = {
    default:  { name: 'default',  get displayName() { return I18n.t('skin.default'); },   source: 'builtin' },
    eyecare:  { name: 'eyecare',  get displayName() { return I18n.t('skin.eyecare'); },    source: 'builtin' },
    contrast: { name: 'contrast', get displayName() { return I18n.t('skin.contrast'); },   source: 'builtin' }
};
window.BUILTIN_SKINS = BUILTIN_SKINS;

/** 本地皮肤注册表 name -> meta（由设置页 list 填充，启动时也可为空） */
var LOCAL_SKINS = window.LOCAL_SKINS || {};
window.LOCAL_SKINS = LOCAL_SKINS;

function isBuiltinSkin(name) {
    return !!(name && BUILTIN_SKINS[name]);
}

function ensureSkinStyleLink() {
    var el = document.getElementById('skinStyle');
    if (!el) {
        el = document.createElement('link');
        el.id = 'skinStyle';
        el.rel = 'stylesheet';
        document.head.appendChild(el);
    }
    return el;
}

/** 当前工作区查询串（统一入口 window.wsAndSuffix，见 app-base.js） */
function skinWsQuery() {
    return window.wsAndSuffix();
}

/** 预置皮肤：static/skin/<name>/skin.css */
function builtinSkinCssUrl(skinName) {
    return '/skin/' + encodeURIComponent(skinName || 'default') + '/skin.css';
}

/** 本地安装皮肤：经服务端代理（含相对 url 改写） */
function localSkinCssUrl(skinName) {
    return '/web/settings/skins/file?name=' + encodeURIComponent(skinName) +
        '&file=skin.css&_=' + Date.now() + skinWsQuery();
}

function loadSkinCss(skinName, source) {
    var el = ensureSkinStyleLink();
    if (source === 'local') {
        el.href = localSkinCssUrl(skinName);
    } else {
        el.href = builtinSkinCssUrl(skinName) + '?_=' + Date.now();
    }
}

function clearSkinCss() {
    var el = document.getElementById('skinStyle');
    if (el) {
        // 回到默认目录下的空 skin.css，避免残留本地/其它皮肤样式
        el.href = builtinSkinCssUrl('default');
    }
}

/**
 * 应用皮肤。options.source: 'builtin'|'local'（可选，缺省时自动判断）
 * options.persistServer: 是否同步到后端 activeSkin（默认 false，由调用方决定）
 */
function applySkin(skinName, options) {
    options = options || {};
    if (!skinName) skinName = 'default';

    var source = options.source;
    if (!source) {
        if (isBuiltinSkin(skinName)) source = 'builtin';
        else if (LOCAL_SKINS[skinName] || options.forceLocal) source = 'local';
        else source = 'builtin';
    }

    // 未知本地皮肤：若明确 forceLocal 仍尝试加载；否则回退 default
    if (source === 'local') {
        // ok
    } else if (!isBuiltinSkin(skinName)) {
        skinName = 'default';
        source = 'builtin';
    }

    if (skinName === 'default') {
        $('body').removeAttr('data-skin');
        clearSkinCss();
    } else if (source === 'local') {
        $('body').attr('data-skin', skinName);
        loadSkinCss(skinName, 'local');
    } else {
        // 预置皮肤：static/skin/<name>/skin.css
        $('body').attr('data-skin', skinName);
        loadSkinCss(skinName, 'builtin');
    }

    localStorage.setItem('chat-skin', skinName);
    window.currentSkin = skinName;
    window.currentSkinSource = source;
}
window.applySkin = applySkin;
window.isBuiltinSkin = isBuiltinSkin;

// 启动：先读 localStorage 快速应用；随后用服务端 activeSkin 校准
var currentSkin = localStorage.getItem('chat-skin') || 'default';
if (isBuiltinSkin(currentSkin)) {
    applySkin(currentSkin, { source: 'builtin' });
} else {
    // 可能是本地皮肤：先尝试加载，失败由后续 list/activate 校准
    applySkin(currentSkin, { source: 'local', forceLocal: true });
}

// 异步与服务端对齐（不阻塞首屏）
try {
    $.get('/web/settings/skins/list').done(function (resp) {
        if (!resp || resp.code !== 200 || !resp.data) return;
        var active = resp.data.activeSkin || 'default';
        var skins = resp.data.skins || [];
        LOCAL_SKINS = window.LOCAL_SKINS = {};
        skins.forEach(function (s) {
            if (s && s.source === 'local' && s.name) {
                LOCAL_SKINS[s.name] = s;
            }
        });
        var localMeta = null;
        for (var i = 0; i < skins.length; i++) {
            if (skins[i].name === active) {
                localMeta = skins[i];
                break;
            }
        }
        var src = (localMeta && localMeta.source === 'local') ? 'local' : 'builtin';
        if (active !== window.currentSkin || src !== window.currentSkinSource) {
            applySkin(active, { source: src, forceLocal: src === 'local' });
        }
    });
} catch (e) { /* ignore */ }

// 字体：用服务端配置校准首屏的 localStorage 值
// 同时记录“已持久化基线”，供设置面板放弃预览时回滚（面板自身的 GET 可能还没回来）
try {
    $.get('/web/settings/general').done(function (resp) {
        if (!resp || resp.code !== 200 || !resp.data) return;
        var d = resp.data;
        var baseline = {
            family: d.uiFontFamily || '',
            mono: d.uiFontMono || '',
            scale: d.uiFontScale != null ? d.uiFontScale : 1
        };
        window.savedFontBaseline = baseline;
        // 若用户已在设置面板里预览过，别用服务端值把预览覆盖掉（仅补基线）
        if (!window._fontPreviewDirty) applyFont(baseline);
    });
} catch (e) { /* ignore */ }

/* ===== View Switch ===== */
