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
    var activeTab = window.UiState ? window.UiState.get('other-active-tab', 'agents') : 'agents';
    var pendingOptions = null;
    var tabNames = {agents:'settings.tab.agents', skills:'settings.tab.skills', mcp:'settings.tab.mcp', mounts:'settings.tab.mounts', memory:'sidebar.memory'};
    var tabOrder = ['agents', 'skills', 'mcp', 'mounts', 'memory'];

    if (window.UiState) {
        window.UiState.ready(function () {
            activeTab = window.UiState.get('other-active-tab', 'agents');
            if (manager && manager.active() === 'other') setTab(activeTab);
        });
    }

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
        if (window.UiState) window.UiState.set('other-active-tab', tab);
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
        }).join('') + '</nav></div>';
        content.innerHTML = '<section class="other-panel" id="otherPanel"></section>';
        header.removeEventListener('click', onTabClick);
        header.addEventListener('click', onTabClick);
        if (window.I18n) I18n.apply(header);
    }
    function onTabClick(e) {
        var btn = e.target.closest('[data-other-tab]');
        if (btn) setTab(btn.getAttribute('data-other-tab'));
    }
    if (nav) nav.addEventListener('click', function () { open(); });
    window.openOtherTab = open;
    window.selectOtherTab = function (tab) { if (manager.active() !== 'other') open(tab); else setTab(tab); };
    window.closeOtherView = function () { if (manager.active() === 'other') manager.close('other'); };
})();
