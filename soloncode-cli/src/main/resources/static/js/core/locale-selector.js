    (function() {
        // 语言列表：后续新增语言只需在此数组追加一项即可（i18nKey 存在时显示名走翻译）
        var LOCALES = [
            { code: 'system', label: '跟随系统', i18nKey: 'general.language.system' },
            { code: 'zh-CN', label: '简体中文' },
            { code: 'zh-TW', label: '繁體中文' },
            { code: 'en',    label: 'English' },
            { code: 'ja',    label: '日本語' },
            { code: 'ko',    label: '한국어' },
            { code: 'de',    label: 'Deutsch' },
            { code: 'fr',    label: 'Français' },
            { code: 'es',    label: 'Español' },
            { code: 'it',    label: 'Italiano' },
            { code: 'ru',    label: 'Русский' },
            { code: 'ar',    label: 'العربية' },
            { code: 'br',    label: 'Português (BR)' },
            { code: 'th',    label: 'ไทย' },
            { code: 'vi',    label: 'Tiếng Việt' },
            { code: 'pl',    label: 'Polski' },
            { code: 'bn',    label: 'বাংলা' },
            { code: 'bs',    label: 'Bosanski' },
            { code: 'da',    label: 'Dansk' },
            { code: 'gr',    label: 'Ελληνικά' },
            { code: 'no',    label: 'Norsk' },
            { code: 'tr',    label: 'Türkçe' },
            { code: 'uk',    label: 'Українська' }
        ];

        function getCurrentLocale() {
            return (window.I18n && window.I18n.getLocale) ? window.I18n.getLocale()
                 : (window.UiState ? UiState.get('sc-locale', 'zh-CN') : 'zh-CN');
        }

        // 实际选中项：跟随系统模式下显示为 system 项
        function getActiveLocale() {
            return (window.I18n && window.I18n.isSystemMode && window.I18n.isSystemMode())
                 ? 'system' : getCurrentLocale();
        }

        // 选项显示名：优先 i18nKey 翻译；翻译不可用（语言包未就绪/缺 key）时回退本地化名称，避免显示裸 key
        function localeLabel(loc) {
            if (loc.i18nKey && window.I18n) {
                var v = window.I18n.t(loc.i18nKey);
                if (v !== loc.i18nKey) return v;
            }
            return loc.label;
        }

        function syncLocaleSelectorUI() {
            var current = getActiveLocale();
            var nameEl  = document.getElementById('localeSelectorName');
            var dropdown = document.getElementById('localeSelectorDropdown');
            if (!nameEl) return;
            // 更新触发器显示名
            for (var i = 0; i < LOCALES.length; i++) {
                if (LOCALES[i].code === current) { nameEl.textContent = localeLabel(LOCALES[i]); break; }
            }
            // 更新下拉项 active 状态
            if (dropdown) {
                var items = dropdown.querySelectorAll('.locale-selector-item');
                for (var j = 0; j < items.length; j++) {
                    items[j].classList.toggle('active', items[j].dataset.code === current);
                }
            }
        }

        function buildDropdownItems() {
            var dropdown = document.getElementById('localeSelectorDropdown');
            if (!dropdown || dropdown.children.length > 0) return; // 只构建一次
            var current = getActiveLocale();
            LOCALES.forEach(function(loc) {
                var item = document.createElement('div');
                item.className = 'locale-selector-item' + (loc.code === current ? ' active' : '');
                item.textContent = localeLabel(loc);
                item.dataset.code = loc.code;
                item.addEventListener('click', function(e) {
                    e.stopPropagation();
                    closeLocaleDropdown();
                    if (window.I18n) window.I18n.switch(loc.code);
                });
                dropdown.appendChild(item);
            });
        }

        function closeLocaleDropdown() {
            var sel = document.getElementById('localeSelector');
            if (sel) sel.classList.remove('open');
        }

        var trigger = document.getElementById('localeSelectorCurrent');
        if (trigger) {
            trigger.addEventListener('click', function(e) {
                e.stopPropagation();
                var sel = document.getElementById('localeSelector');
                if (!sel) return;
                if (sel.classList.contains('open')) {
                    sel.classList.remove('open');
                } else {
                    buildDropdownItems();
                    syncLocaleSelectorUI();
                    sel.classList.add('open');
                }
            });
        }

        // 点击其他区域关闭
        document.addEventListener('click', closeLocaleDropdown);
        // 语言切换后同步触发器显示名与选中状态
        document.addEventListener('i18n:switched', syncLocaleSelectorUI);
        // 语言包加载完成（含首次启动异步加载）后刷新显示名，避免启动时语言包未就绪显示裸 key
        document.addEventListener('i18n:loaded', syncLocaleSelectorUI);
        // 页面初始化同步
        document.addEventListener('DOMContentLoaded', syncLocaleSelectorUI);
    })();
