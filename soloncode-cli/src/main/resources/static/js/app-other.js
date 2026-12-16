/* Other hub hosts existing settings panels in the independent management surface. */
(function () {
    'use strict';
    var nav = document.getElementById('otherNavBtn');
    var manager = window.ManagementViewer;
    var viewer = document.getElementById('managementViewer');
    var content = document.getElementById('managementViewerContent');
    var header = document.getElementById('otherViewHeader');
    var settingsBody = document.querySelector('.settings-body');
    var activeContent = null;
    var activeTab = 'agents';
    var pendingOptions = null;
    var tabNames = {agents:'settings.tab.agents', skills:'settings.tab.skills', mcp:'settings.tab.mcp', mounts:'settings.tab.mounts', memory:'sidebar.memory'};
    var tabOrder = ['agents', 'skills', 'mcp', 'mounts', 'memory'];

    function restoreContent() {
        if (typeof window.suspendMemoryView === 'function') window.suspendMemoryView();
        if (activeContent) {
            activeContent.classList.remove('module-page');
            if (settingsBody) settingsBody.appendChild(activeContent);
        }
        activeContent = null;
    }
    function restoreButtons() {
        ['managementMemoryNew','managementMemoryOrganize','managementMemoryClear'].forEach(function (id) {
            var button = document.getElementById(id), stash = document.getElementById('moduleActionStash');
            if (button && stash) stash.appendChild(button);
        });
    }
    function close() {
        restoreContent();
        restoreButtons();
        if (header) header.innerHTML = '';
        if (content) content.innerHTML = '';
        var defaultSettingsTab = document.querySelector('.settings-tab[data-tab="general"]');
        var active = document.querySelector('.settings-tab.active');
        if (defaultSettingsTab && active && ['agents','skills','mcp','mounts'].indexOf(active.getAttribute('data-tab')) >= 0) defaultSettingsTab.click();
    }
    if (manager) manager.setCloseHook('other', close);

    function setTab(tab) {
        if (tabOrder.indexOf(tab) < 0) tab = 'agents';
        activeTab = tab;
        header.querySelectorAll('[data-other-tab]').forEach(function (b) {
            var on = b.getAttribute('data-other-tab') === tab;
            b.classList.toggle('active', on);
            b.setAttribute('aria-selected', on ? 'true' : 'false');
        });
        restoreContent();
        restoreButtons();
        var panelHost = document.getElementById('otherPanel');
        if (!panelHost) return;
        panelHost.innerHTML = '';
        if (tab === 'memory') {
            if (typeof window.renderMemoryInOther === 'function') window.renderMemoryInOther();
            return;
        }
        if (!window.__settingsModulesReady) {
            window.loadSettingsModules().then(function () {
                if (manager.active() === 'other' && activeTab === tab) activateSettingsTab(tab);
            });
        } else activateSettingsTab(tab);
    }
    function activateSettingsTab(tab) {
        if (!document.querySelector('.settings-tab[data-tab="' + tab + '"]')) return;
        window.activateSettingsTab(tab);
        var panel = document.getElementById({agents:'settingsTabAgents',skills:'settingsTabSkills',mcp:'settingsTabMcp',mounts:'settingsTabMounts'}[tab]);
        if (panel) {
            activeContent = panel;
            var target = document.getElementById('otherPanel');
            if (target) target.appendChild(panel);
            panel.classList.add('active', 'module-page');
        }
        var opts = pendingOptions;
        pendingOptions = null;
        if (opts && opts.view) {
            if (tab === 'skills' && window._skillModule) window._skillModule.resetAndLoad(opts.view);
            else if (tab === 'mcp' && window._settingsMcpMarket && opts.view === 'market') {
                window._settingsMcpMarket.reset(); window._settingsMcpMarket.show();
            }
        }
    }
    function open(tab, opts) {
        if (!manager || !viewer || !content) return;
        // Keep the settings overlay and the management surface mutually exclusive.
        // Its panel may be moved into #otherPanel while the settings tab remains
        // selected, which otherwise leaves Settings with a selected-but-empty tab.
        var settingsOverlay = document.getElementById('settingsOverlay');
        if (settingsOverlay && settingsOverlay.style.display !== 'none'
            && typeof window.closeSettingsPanel === 'function') {
            window.closeSettingsPanel();
        }
        pendingOptions = opts || null;
        var targetTab = tab || activeTab;
        if (manager.active() !== 'other') {
            manager.open('other', '', function () { renderShell(); setTab(targetTab); });
        } else {
            setTab(targetTab);
        }
    }
    function renderShell() {
        header.innerHTML = '<div class="other-nav"><nav class="other-tabs" role="tablist">' + tabOrder.map(function (t) {
            return '<button type="button" class="other-tab" data-other-tab="' + t + '" role="tab" aria-selected="false" data-i18n="' + tabNames[t] + '">' + I18n.t(tabNames[t]) + '</button>';
        }).join('') + '</nav><div class="other-tab-actions" id="otherTabActions"><button type="button" class="module-view-control" id="otherViewFullscreen" title="全屏" data-i18n-title="centerViewer.fullscreen" aria-label="全屏"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M8 3H5a2 2 0 0 0-2 2v3m18 0V5a2 2 0 0 0-2-2h-3m0 18h3a2 2 0 0 0 2-2v-3M3 16v3a2 2 0 0 0 2 2h3"/></svg></button><button type="button" class="module-view-control" id="otherViewClose" title="关闭 (Esc)" data-i18n-title="centerViewer.close" aria-label="关闭 (Esc)" data-i18n-aria="centerViewer.close"><svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><path d="M18 6 6 18M6 6l12 12"/></svg></button></div></div>';
        content.innerHTML = '<section class="other-panel" id="otherPanel"></section>';
        header.removeEventListener('click', onTabClick);
        header.addEventListener('click', onTabClick);
        if (window.I18n) I18n.apply(header);
        if (manager.refreshControls) manager.refreshControls();
        document.getElementById('otherViewFullscreen').addEventListener('click', function () { manager.fullscreen(); });
        document.getElementById('otherViewClose').addEventListener('click', function () { manager.close('other'); });
    }
    function onTabClick(e) {
        var btn = e.target.closest('[data-other-tab]');
        if (btn) setTab(btn.getAttribute('data-other-tab'));
    }
    if (nav) nav.addEventListener('click', function () { open('agents'); });
    window.openOtherTab = open;
    window.selectOtherTab = function (tab) { if (manager.active() !== 'other') open(tab); else setTab(tab); };
    window.closeOtherView = function () { if (manager.active() === 'other') manager.close('other'); };
})();
