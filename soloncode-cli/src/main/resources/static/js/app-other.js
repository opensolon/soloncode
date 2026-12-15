/* Other hub: hosts the existing settings panels in the shared center viewer without cloning their IDs or logic. */
(function () {
    'use strict';
    var nav = document.getElementById('otherNavBtn');
    var headerActions = document.querySelector('.center-viewer-header-actions');
    var fullscreenBtn = document.getElementById('centerViewerFullscreen');
    var closeBtn = document.getElementById('centerViewerClose');
    var viewer = document.getElementById('centerViewer');
    var content = document.getElementById('centerViewerContent');
    var newView = document.getElementById('newChatView');
    var chatView = document.getElementById('chatView');
    var label = document.getElementById('centerViewerLabel');
    var file = document.getElementById('centerViewerFile');
    var settingsBody = document.querySelector('.settings-body');
    var activeContent = null;
    var activeTab = 'agents';
    var pendingOptions = null;
    var tabNames = {agents:'settings.tab.agents', skills:'settings.tab.skills', mcp:'settings.tab.mcp', mounts:'settings.tab.mounts', memory:'sidebar.memory'};
    var tabOrder = ['agents', 'skills', 'mcp', 'mounts', 'memory'];

    function restoreContent() {
        if (activeContent) {
            activeContent.classList.remove('module-page');
            if (settingsBody) settingsBody.appendChild(activeContent);
        }
        activeContent = null;
    }
    function setTab(tab) {
        if (tabOrder.indexOf(tab) < 0) tab = 'agents';
        activeTab = tab;
        var buttons = content.querySelectorAll('[data-other-tab]');
        Array.prototype.forEach.call(buttons, function (b) {
            var on = b.getAttribute('data-other-tab') === tab;
            b.classList.toggle('active', on);
            b.setAttribute('aria-selected', on ? 'true' : 'false');
        });
        if (tab === 'memory') {
            restoreContent();
            moveMemoryActions(null);
            if (typeof window.renderMemoryInOther === 'function') window.renderMemoryInOther();
            return;
        }
        restoreContent();
        moveMemoryActions(null);
        var targetPanel = document.getElementById('otherPanel');
        if (targetPanel) targetPanel.innerHTML = '';
        if (label) label.textContent = I18n.t('sidebar.other');
        ['centerViewerMemNew','centerViewerMemClear','centerViewerMemOrganize'].forEach(function(id){var el=document.getElementById(id); if(el) el.style.display='none';});
        if (!window.__settingsModulesReady) {
            window.loadSettingsModules().then(function () {
                if (document.body.classList.contains('other-active') && activeTab === tab) activateSettingsTab(tab);
            });
        } else activateSettingsTab(tab);
    }
    function moveMemoryActions(target) {
        ['centerViewerMemNew', 'centerViewerMemOrganize', 'centerViewerMemClear'].forEach(function (id) {
            var button = document.getElementById(id);
            if (!button) return;
            if (target) target.appendChild(button);
            else if (headerActions) {
                // 全屏和关闭按钮在容器导航栏中时，不再是 headerActions 的子节点。
                var anchor = fullscreenBtn && fullscreenBtn.parentNode === headerActions ? fullscreenBtn
                    : (closeBtn && closeBtn.parentNode === headerActions ? closeBtn : null);
                headerActions.insertBefore(button, anchor);
            }
        });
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
                window._settingsMcpMarket.reset();
                window._settingsMcpMarket.show();
            }
        }
    }
    function open(tab, opts) {
        if (!viewer || !content) return;
        if (content.querySelector('.automation-page') && typeof window.closeAutomationViewer === 'function') {
            window.closeAutomationViewer();
            var automationNav = document.getElementById('automationNavBtn');
            if (automationNav) automationNav.classList.remove('active');
        }
        document.body.classList.add('memory-active', 'memory-view-wide', 'other-active');
        if (newView) newView.style.display = 'none';
        if (chatView) chatView.style.display = 'none';
        viewer.classList.add('mem-overlay');
        viewer.style.display = 'flex';
        if (label) label.textContent = I18n.t('sidebar.other');
        if (file) file.textContent = '';
        ['centerViewerMdToggle','centerViewerCopyBtn','centerViewerMemNew','centerViewerMemClear','centerViewerMemOrganize','centerViewerAutoNew'].forEach(function(id){var el=document.getElementById(id); if(el) el.style.display='none';});
        viewer.classList.add('other-view');
        restoreContent();
        // 重建壳前先收回共享操作按钮，避免被 innerHTML 一并移除。
        moveMemoryActions(null);
        if (headerActions) { if (fullscreenBtn) headerActions.appendChild(fullscreenBtn); if (closeBtn) headerActions.appendChild(closeBtn); }
        if (fullscreenBtn) fullscreenBtn.style.display = '';
        if (closeBtn) closeBtn.style.display = '';
        content.innerHTML = '<nav class="other-tabs" role="tablist">' + tabOrder.map(function(t){return '<button type="button" class="other-tab" data-other-tab="'+t+'" role="tab" aria-selected="false" data-i18n="'+tabNames[t]+'">'+I18n.t(tabNames[t])+'</button>';}).join('') + '<span class="other-tabs-spacer"></span><div class="other-tab-actions" id="otherTabActions"></div></nav><section class="other-panel" id="otherPanel"></section>';
        var actions = document.getElementById('otherTabActions');
        if (actions) { if (fullscreenBtn) actions.appendChild(fullscreenBtn); if (closeBtn) actions.appendChild(closeBtn); }
        content.addEventListener('click', onTabClick);
        nav.classList.add('active');
        pendingOptions = opts || null;
        setTab(tab || activeTab);
    }
    function onTabClick(e) {
        var btn = e.target.closest('[data-other-tab]');
        if (btn) setTab(btn.getAttribute('data-other-tab'));
    }
    function close() {
        if (!document.body.classList.contains('other-active')) return;
        restoreContent();
        moveMemoryActions(null);
        if (headerActions) { if (fullscreenBtn) headerActions.appendChild(fullscreenBtn); if (closeBtn) headerActions.appendChild(closeBtn); }
        if (content) { content.removeEventListener('click', onTabClick); content.innerHTML = ''; }
        document.body.classList.remove('other-active', 'memory-active', 'memory-view-wide');
        if (viewer) { viewer.style.display = 'none'; viewer.classList.remove('mem-overlay', 'other-view'); }
        if (chatView) chatView.style.display = '';
        if (newView) newView.style.display = '';
        if (chatView && chatView.classList.contains('active') && newView) newView.style.display = 'none';
        if (nav) nav.classList.remove('active');
        var defaultSettingsTab = document.querySelector('.settings-tab[data-tab="general"]');
        if (defaultSettingsTab && document.querySelector('.settings-tab.active') && ['agents', 'skills', 'mcp', 'mounts'].indexOf(document.querySelector('.settings-tab.active').getAttribute('data-tab')) >= 0) defaultSettingsTab.click();
    }
    if (nav) nav.addEventListener('click', function(){open('agents');});
    if (closeBtn) closeBtn.addEventListener('click', close);
    window.openOtherTab = function(tab, opts){open(tab, opts);};
    window.selectOtherTab = function(tab){if (!document.body.classList.contains('other-active')) open(tab); else setTab(tab);};
    window.closeOtherView = close;
})();
