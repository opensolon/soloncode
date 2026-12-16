/* Small lifecycle controller for the independent management surface. */
(function () {
    'use strict';
    var viewer = document.getElementById('managementViewer');
    var content = document.getElementById('managementViewerContent');
    var automationHeader = document.getElementById('moduleViewHeader');
    var otherHeader = document.getElementById('otherViewHeader');
    var titleNode = document.getElementById('moduleViewTitle');
    var fullscreen = document.getElementById('moduleViewFullscreen');
    var closeButton = document.getElementById('moduleViewClose');
    var editOverlay = document.getElementById('editFormOverlay');
    var editPanel = document.getElementById('editFormPanel');
    var editFormState = null;
    var current = null;
    var openVersion = 0;
    var closeHooks = {};

    function restoreMainView() {
        var chat = document.getElementById('chatView');
        var welcome = document.getElementById('newChatView');
        if (chat) chat.style.display = '';
        if (welcome) welcome.style.display = '';
        if (chat && chat.classList.contains('active') && welcome) welcome.style.display = 'none';
        document.body.classList.remove('memory-active', 'memory-view-wide', 'other-active');
    }
    function hide() {
        if (window.EditFormPanel && window.EditFormPanel.active()) window.EditFormPanel.hide(true);
        if (document.fullscreenElement === viewer && document.exitFullscreen) document.exitFullscreen().catch(function () {});
        viewer.style.display = 'none';
        viewer.classList.remove('mem-overlay', 'module-view', 'other-view');
        automationHeader.style.display = 'none';
        otherHeader.style.display = 'none';
        content.innerHTML = '';
        current = null;
        restoreMainView();
    }
    function close(expected) {
        openVersion++;
        if (!current || (expected && current !== expected)) return;
        var name = current;
        if (closeHooks[name]) closeHooks[name]();
        hide();
    }
    function openNow(name, title) {
        if (current && current !== name) close(current);
        var chat = document.getElementById('chatView');
        var welcome = document.getElementById('newChatView');
        if (chat) chat.style.display = 'none';
        if (welcome) welcome.style.display = 'none';
        document.body.classList.remove('memory-active', 'memory-view-wide', 'other-active');
        document.body.classList.add('memory-active', 'memory-view-wide');
        viewer.classList.add('mem-overlay');
        viewer.classList.toggle('module-view', name === 'automation');
        viewer.classList.toggle('other-view', name === 'other');
        automationHeader.style.display = name === 'automation' ? 'flex' : 'none';
        otherHeader.style.display = name === 'other' ? 'flex' : 'none';
        if (name === 'other') document.body.classList.add('other-active');
        else document.body.classList.remove('other-active');
        if (titleNode) titleNode.textContent = title || '';
        viewer.style.display = 'flex';
        current = name;
        updateControlLabels();
        return true;
    }
    function open(name, title, ready) {
        if (!viewer || !content) return false;
        if (current && current !== name) close(current);
        var generation = ++openVersion;
        var center = document.getElementById('centerViewer');
        if (center && center.style.display !== 'none') {
            // Never hide a file editor ourselves: Git owns dirty confirmation and viewer flags.
            if (typeof window.prepareCenterViewerForManagement !== 'function') return false;
            window.prepareCenterViewerForManagement(function () {
                if (generation !== openVersion) return;
                openNow(name, title);
                if (ready) ready();
            });
            return true;
        }
        openNow(name, title);
        if (ready) ready();
        return true;
    }
    function updateControlLabels() {
        if (!window.I18n) return;
        document.querySelectorAll('#moduleViewClose, #otherViewClose').forEach(function (button) {
            button.title = I18n.t('centerViewer.close');
            button.setAttribute('aria-label', button.title);
        });
        var active = document.fullscreenElement === viewer;
        var key = active ? 'gitdiff.exitFullscreen' : 'centerViewer.fullscreen';
        document.querySelectorAll('#moduleViewFullscreen, #otherViewFullscreen').forEach(function (button) {
            button.title = I18n.t(key);
            button.setAttribute('aria-label', button.title);
        });
    }
    function toggleFullscreen() {
        if (!current) return;
        if (document.fullscreenElement === viewer) {
            if (document.exitFullscreen) document.exitFullscreen().catch(function () {});
        } else if (viewer.requestFullscreen) {
            viewer.requestFullscreen().catch(function (e) { console.warn('[management] fullscreen error', e); });
        }
    }
    if (closeButton) closeButton.addEventListener('click', function () { close(); });
    if (fullscreen) fullscreen.addEventListener('click', toggleFullscreen);
    document.addEventListener('i18n:switched', updateControlLabels);
    document.addEventListener('keydown', function (e) { if (e.key === 'Escape' && current) close(); });
    function refreshControls() {
        var active = document.fullscreenElement === viewer;
        var svg = active
            ? '<path d="M4 14h6v6m10-10h-6V4M4 10h6V4m10 10h-6v6"/>'
            : '<path d="M8 3H5a2 2 0 0 0-2 2v3m18 0V5a2 2 0 0 0-2-2h-3m0 18h3a2 2 0 0 0 2-2v-3M3 16v3a2 2 0 0 0 2 2h3"/>';
        document.querySelectorAll('#moduleViewFullscreen, #otherViewFullscreen').forEach(function (button) {
            button.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round">' + svg + '</svg>';
        });
        updateControlLabels();
    }
    document.addEventListener('fullscreenchange', refreshControls);
    window.ManagementViewer = {
        viewer: viewer, content: content,
        open: open,
        close: close,
        active: function () { return current; },
        setCloseHook: function (name, fn) { closeHooks[name] = fn; },
        refreshControls: refreshControls,
        fullscreen: toggleFullscreen
    };
    window.closeManagementViewer = function () { close(); };

    function restoreEditForm() {
        if (!editFormState) return null;
        var state = editFormState;
        editFormState = null;
        state.hiddenControls.forEach(function (item) { item.element.style.display = item.display; });
        if (state.marker.parentNode) {
            state.marker.parentNode.insertBefore(state.element, state.marker);
            state.marker.parentNode.removeChild(state.marker);
        }
        editPanel.innerHTML = '';
        editOverlay.style.display = 'none';
        return state;
    }
    function makeEditCloseButton() {
        var button = document.createElement('button');
        button.type = 'button';
        button.className = 'edit-form-close';
        button.setAttribute('aria-label', I18n.t('common.close'));
        button.title = I18n.t('common.close');
        button.innerHTML = '<svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M18 6 6 18M6 6l12 12"/></svg>';
        button.addEventListener('click', function () { window.EditFormPanel.hide(false); });
        return button;
    }
    window.EditFormPanel = {
        show: function (element, onClose, options) {
            if (!element || !editOverlay || !editPanel) return;
            options = options || {};
            restoreEditForm();
            var marker = document.createComment('edit-form-placeholder');
            element.parentNode.insertBefore(marker, element);
            var hiddenControls = [];
            var selectors = [];
            if (options.hideBack) selectors.push('.settings-back-btn');
            if (options.hideCancel) selectors.push('.auto-cancel', '.memory-cancel');
            if (selectors.length) element.querySelectorAll(selectors.join(',')).forEach(function (control) {
                hiddenControls.push({element: control, display: control.style.display});
                control.style.display = 'none';
            });
            editFormState = {element: element, marker: marker, onClose: onClose, hiddenControls: hiddenControls};
            editPanel.appendChild(element);
            editPanel.appendChild(makeEditCloseButton());
            editOverlay.style.display = 'flex';
            var firstInput = element.querySelector('input:not([type="hidden"]), textarea, select, [tabindex="0"]');
            if (firstInput) setTimeout(function () { firstInput.focus(); }, 0);
        },
        hide: function (silent) {
            var state = restoreEditForm();
            if (state && !silent && typeof state.onClose === 'function') state.onClose();
        },
        active: function () { return !!editFormState; }
    };
    if (editOverlay) {
        editOverlay.addEventListener('click', function (e) {
            if (e.target === editOverlay) window.EditFormPanel.hide(false);
        });
    }
    document.addEventListener('keydown', function (e) {
        if (e.key === 'Escape' && window.EditFormPanel && window.EditFormPanel.active()) {
            e.stopPropagation();
            window.EditFormPanel.hide(false);
        }
    }, true);
})();
