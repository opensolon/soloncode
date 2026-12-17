    (function () {
        // 核心必须先于子模块；子模块彼此无依赖，可并行
        var SETTINGS_CORE = '/js/settings/settings-panel.js';
        var SETTINGS_MODULES = [
            '/js/settings/settings-general.js',
            '/js/settings/settings-permission.js',
            '/js/management/management-agents.js',
            '/js/settings/settings-llm.js',
            '/js/management/management-mounts.js',
            '/js/management/management-mcp.js',
            '/js/management/management-mcp-market.js',
            '/js/settings/settings-openapi.js',
            '/js/settings/settings-llm-providers.js',
            '/js/management/management-skills.js',
            '/js/settings/settings-skin.js'
        ];
        var settingsLoading = null;
        var realOpenSettingsTab = null;

        function loadOneScript(src) {
            return new Promise(function (resolve, reject) {
                if (typeof loadScriptOnce === 'function') {
                    loadScriptOnce(src, function (err) {
                        if (err) reject(err);
                        else resolve();
                    });
                    return;
                }
                var s = document.createElement('script');
                s.src = src;
                s.async = true;
                s.onload = function () { resolve(); };
                s.onerror = function () { reject(new Error('Failed to load ' + src)); };
                document.head.appendChild(s);
            });
        }

        function loadSettingsModules() {
            if (window.__settingsModulesReady) return Promise.resolve();
            if (settingsLoading) return settingsLoading;
            settingsLoading = loadOneScript(SETTINGS_CORE)
                .then(function () {
                    return Promise.all(SETTINGS_MODULES.map(loadOneScript));
                })
                .then(function () {
                    window.__settingsModulesReady = true;
                    settingsLoading = null;
                })
                .catch(function (err) {
                    // 允许下次点击重试
                    settingsLoading = null;
                    window.__settingsModulesReady = false;
                    console.warn('[settings] load failed', err);
                    throw err;
                });
            return settingsLoading;
        }
        window.loadSettingsModules = loadSettingsModules;

        function toastSettingsError() {
            if (window.layer && typeof layer.msg === 'function') {
                layer.msg((window.I18n ? window.I18n.t('toast.settingsLoadFailed') : '\u8bbe\u7f6e\u6a21\u5757\u52a0\u8f7d\u5931\u8d25\uff0c\u8bf7\u91cd\u8bd5'), { icon: 2, time: 3000, offset: '120px' });
            } else {
                console.error('[settings] modules failed to load');
            }
        }

        function openSettingsAfterReady(tab, opts) {
            loadSettingsModules().then(function () {
                if (['agents', 'skills', 'mcp', 'mounts'].indexOf(tab) >= 0 && typeof window.openOtherTab === 'function') {
                    window.openOtherTab(tab, opts);
                    return;
                }
                if (typeof realOpenSettingsTab === 'function') {
                    realOpenSettingsTab(tab || 'general', opts);
                    return;
                }
                var overlay = document.getElementById('settingsOverlay');
                if (overlay) overlay.style.display = 'flex';
                if (tab) {
                    var tabBtn = document.querySelector('.settings-tab[data-tab="' + tab + '"]');
                    if (tabBtn) tabBtn.click();
                }
            }).catch(function () {
                toastSettingsError();
            });
        }

        // 捕获阶段拦截设置按钮：首次点击先加载模块
        document.addEventListener('click', function (e) {
            var btn = e.target && e.target.closest ? e.target.closest('#settingsBtn') : null;
            if (!btn) return;
            if (window.__settingsModulesReady) return;
            e.preventDefault();
            e.stopPropagation();
            openSettingsAfterReady(null);
        }, true);

        // 兼容 filer / 选择器「添加」按钮调用 window.openSettingsTab(tab, opts)
        Object.defineProperty(window, 'openSettingsTab', {
            configurable: true,
            enumerable: true,
            get: function () {
                return function (tab, opts) {
                    if (!window.__settingsModulesReady) {
                        openSettingsAfterReady(tab, opts);
                        return;
                    }
                    if (['agents', 'skills', 'mcp', 'mounts'].indexOf(tab) >= 0 && typeof window.openOtherTab === 'function') {
                        window.openOtherTab(tab, opts);
                        return;
                    }
                    if (typeof realOpenSettingsTab === 'function') realOpenSettingsTab(tab, opts);
                };
            },
            set: function (fn) {
                // app-settings.js 赋值时保存真实实现
                realOpenSettingsTab = fn;
            }
        });
    })();
