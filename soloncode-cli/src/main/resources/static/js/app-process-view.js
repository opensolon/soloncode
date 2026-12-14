/* Presentation-only grouping of consecutive thought/tool activity.
 * Never move source nodes: reason indexes, pending tools, replay and approval keep their DOM identity.
 * Text, errors, user input, tasks and UI blocks are boundaries. A task's body is a separate scope.
 */
(function(root) {
    'use strict';
    var sequence = 0;
    function tr(key, params) { return root.I18n.t(key, params); }
    function is(el, name) { return el.classList.contains(name); }
    function text(el, selector) {
        var found = el.querySelector(selector);
        return found ? found.textContent.trim() : '';
    }
    function put(el, value) { if (el.textContent !== value) el.textContent = value; }
    function createGroup(first) {
        var header = document.createElement('button');
        header.type = 'button';
        header.className = 'process-summary';
        header.innerHTML = '<span class="process-chevron" aria-hidden="true"></span>'
            + '<span class="process-title"></span><span class="process-count"></span>'
            + '<span class="process-state"></span><span class="process-action"></span>';
        var group = { header: header, members: [], userOpen: null, first: first };
        header.addEventListener('click', function() {
            group.userOpen = header.getAttribute('aria-expanded') !== 'true';
            display(group);
        });
        first._processViewGroup = group;
        return group;
    }
    function display(group) {
        var open = group.userOpen == null ? group.defaultOpen : group.userOpen;
        var header = group.header;
        header.setAttribute('aria-expanded', String(open));
        group.members.forEach(function(member) {
            member.classList.toggle('process-member-hidden', !open);
        });
        if (group.scope) updateShells(group.scope);
    }
    function updateShells(scope) {
        var shells = scope.querySelectorAll('.reason-group, .main-stream-segment');
        for (var i = shells.length - 1; i >= 0; i--) {
            var shell = shells[i];
            var visible = Array.prototype.some.call(shell.children, function(child) {
                if (is(child, 'process-member-hidden') || is(child, 'process-shell-empty')) return false;
                if (is(child, 'md-content') && !child.textContent.trim() && !child.children.length) return false;
                return true;
            });
            shell.classList.toggle('process-shell-empty', !visible);
        }
    }
    function refresh(scope, options) {
        if (!scope) return;
        options = options || {};
        // Only reconcile groups that still live in this scope. Replay rows are merged into the history
        // row; a stale scope must never delete or unhide groups whose nodes have moved elsewhere.
        var previous = (scope._processViewGroups || []).filter(function(group) {
            return group.scope === scope && scope.contains(group.first);
        });
        previous.forEach(function(group) {
            group.members.forEach(function(member) { member.classList.remove('process-member-hidden', 'process-member'); });
        });
        // A managed inner batch renders its members in a flat display:contents flow. Save the user's
        // choice before temporarily revealing members so DOM reconciliation cannot reopen the batch.
        var managedBatches = scope.querySelectorAll('.tool-batch.process-managed-batch');
        for (var mb = 0; mb < managedBatches.length; mb++) {
            managedBatches[mb]._processWasExpanded = managedBatches[mb].classList.contains('expanded');
        }
        var runs = [], members = [];
        function boundary() {
            if (members.length) runs.push(members);
            members = [];
        }
        function walk(parent) {
            Array.prototype.slice.call(parent.children).forEach(function(el) {
                if (is(el, 'process-summary') || is(el, 'inline-thinking')) return;
                if (is(el, 'reason-group') || is(el, 'main-stream-segment')) {
                    walk(el);
                } else if (is(el, 'task-group')) {
                    boundary();
                    var body = el.querySelector('.task-group-body');
                    refresh(body, { ended: !is(el, 'is-running') && !is(el, 'is-background'), stopped: is(el, 'is-interrupted') });
                } else if (is(el, 'tool-batch')) {
                    el.classList.add('process-managed-batch');
                    var priorExpanded = el._processWasExpanded;
                    walk(el.querySelector('.tool-batch-body'));
                    if (priorExpanded != null) el.classList.toggle('expanded', priorExpanded);
                } else if (is(el, 'tool-card') && is(el, 'hitl-pending')) {
                    boundary(); // Approval is always accessible, even when the preceding process is collapsed.
                } else if (is(el, 'tool-card') || is(el, 'reason-group-think')) {
                    members.push(el);
                } else if (is(el, 'md-content') && !el.textContent.trim() && !el.children.length) {
                    // Empty streaming placeholders are not boundaries.
                } else {
                    boundary();
                }
            });
        }
        walk(scope);
        boundary();
        var activeGroups = [];
        runs.forEach(function(items) {
            // A single tool already has a useful parameter header; don't add another fold above it.
            if (items.length === 1 && is(items[0], 'tool-card')) return;
            var first = items[0];
            var group = first._processViewGroup || createGroup(first);
            group.scope = scope;
            group.members = items;
            activeGroups.push(group);
            if (group.header.parentNode !== first.parentNode || group.header.nextElementSibling !== first) {
                first.parentNode.insertBefore(group.header, first);
            }
            var cards = items.filter(function(el) { return is(el, 'tool-card'); });
            var pending = 0, errors = 0, interrupted = 0, thinking = false;
            items.forEach(function(el) {
                if (is(el, 'reason-group-think')) { thinking = thinking || is(el, 'streaming'); return; }
                var icon = el.querySelector('.tool-status-icon');
                if (!icon) return;
                if (is(icon, 'loading')) pending++;
                if (is(icon, 'reject')) errors++;
                if (is(icon, 'warn')) interrupted++;
            });
            var hasPending = pending > 0 || thinking;
            // A following text/interactive boundary closes this run, but pending calls stay running.
            var last = items[items.length - 1];
            var bounded = hasFollowingBoundary(scope, last);
            var running = !options.ended && (hasPending || !bounded);
            var state = errors ? 'error' : (interrupted || (options.stopped && !bounded) ? 'interrupted' : (running ? 'running' : 'done'));
            var status = state === 'error' ? tr('msg.failed') + ' ' + errors
                : state === 'interrupted' ? tr('msg.toolInterrupted')
                    : state === 'running' ? tr('msg.executing') : tr('msg.processDone');
            group.header.setAttribute('data-state', state);
            put(group.header.querySelector('.process-title'), tr('msg.process'));
            put(group.header.querySelector('.process-count'), cards.length ? tr('msg.toolBatch', {n: cards.length}) : tr('msg.thinking'));
            put(group.header.querySelector('.process-state'), status);
            // Parameter-derived action only; never expose output or private reasoning as a header preview.
            var latest = cards.length ? cards[cards.length - 1] : null;
            var action = latest ? [text(latest, '.tool-name'), text(latest, '.tool-args')].filter(Boolean).join(' ') : '';
            put(group.header.querySelector('.process-action'), action);
            group.header.querySelector('.process-action').title = action;
            group.header.setAttribute('aria-label', [tr('msg.process'), cards.length ? tr('msg.toolBatch', {n: cards.length}) : tr('msg.thinking'), status, action].filter(Boolean).join(', '));
            group.header.title = action;
            items.forEach(function(el) {
                if (!el.id) el.id = 'process-member-' + (++sequence);
                el.classList.add('process-member');
            });
            group.header.setAttribute('aria-controls', items.map(function(el) { return el.id; }).join(' '));
            // Compact mode defaults to summary-only; explicit user choices survive every stream update.
            group.defaultOpen = root.cliPrintSimplified === false;
            display(group);
        });
        previous.forEach(function(group) {
            if (activeGroups.indexOf(group) < 0) {
                group.header.remove();
                if (group.first._processViewGroup === group) delete group.first._processViewGroup;
            }
        });
        scope._processViewGroups = activeGroups;
        updateShells(scope);
    }
    // Nodes that are not content: summaries, the live waiting indicator, empty streaming placeholders.
    function isDecoration(el) {
        return is(el, 'process-summary') || is(el, 'inline-thinking')
            || (is(el, 'md-content') && !el.textContent.trim() && !el.children.length);
    }
    function hasFollowingBoundary(scope, node) {
        while (node && node !== scope) {
            var next = node.nextElementSibling;
            while (next && isDecoration(next)) next = next.nextElementSibling;
            if (next) return true;
            node = node.parentElement;
        }
        return false;
    }
    function rowFor(sess) {
        return sess && sess.currentBubbleEl ? sess.currentBubbleEl.closest('.msg-row.assistant') : null;
    }
    function refreshRow(row) {
        if (!row) return;
        var scope = row.querySelector('.msg-bubble > .msg-content');
        // History rows carry the stop as data-interrupted rather than a live flag.
        var stopped = !!row._processStopped || row.hasAttribute('data-interrupted');
        refresh(scope, { ended: !!row._processEnded, stopped: stopped });
    }
    function schedule(sess) {
        var row = rowFor(sess);
        if (!row || row._processRefreshScheduled) return;
        row._processRefreshScheduled = true;
        requestAnimationFrame(function() {
            row._processRefreshScheduled = false;
            if (row.isConnected) refreshRow(row);
        });
    }
    function finish(row, stopped) {
        if (!row) return;
        row._processEnded = true;
        row._processStopped = !!stopped;
        refreshRow(row);
    }
    root.ProcessView = { refresh: refresh, refreshRow: refreshRow, schedule: schedule, finish: finish };
})(typeof window === 'undefined' ? globalThis : window);
