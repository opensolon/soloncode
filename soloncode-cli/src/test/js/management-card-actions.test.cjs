// Run: node --test soloncode-cli/src/test/js/management-card-actions.test.cjs
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '../../main/resources/static');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');
const escape = value => String(value == null ? '' : value).replace(/[&<>"']/g, c => ({'&':'&amp;', '<':'&lt;', '>':'&gt;', '"':'&quot;', "'":'&#39;'}[c]));
const en = JSON.parse(read('i18n/en.json'));
const t = key => { assert.ok(en[key], 'existing translation: ' + key); return en[key]; };
function fn(file, name) {
    const match = read('js/' + file).match(new RegExp('    function ' + name + '\\([^)]*\\) \\{[\\s\\S]*?\\n    \\}'));
    assert.ok(match, file + ':' + name);
    return match[0];
}
function run(source, values = {}) {
    const context = {escapeHtml:escape, escapeAttr:escape, esc:escape, I18n:{t}, ...values};
    vm.createContext(context);
    vm.runInContext(source, context);
    return context;
}
// Tiny strict tree reader: validates generated markup, not CSS geometry or a browser DOM.
function tree(html) {
    const root = {tag:'root', attrs:{}, children:[]};
    const stack = [root];
    for (const m of html.matchAll(/<(\/?)([a-z][\w:-]*)\b([^>]*?)(\/?)>/gi)) {
        const tag = m[2].toLowerCase();
        if (m[1]) {
            assert.equal(stack.at(-1).tag, tag, 'balanced generated markup: ' + m[0]);
            stack.pop();
        } else {
            const attrs = {};
            for (const a of m[3].matchAll(/([\w:-]+)(?:="([^"]*)")?/g)) attrs[a[1]] = a[2] || '';
            const node = {tag, attrs, children:[], parent:stack.at(-1)};
            node.parent.children.push(node);
            if (!m[4] && !['input','img','br','hr'].includes(tag)) stack.push(node);
        }
    }
    assert.equal(stack.length, 1, 'all generated elements closed');
    return root;
}
const has = (node, cls) => (node.attrs.class || '').split(/\s+/).includes(cls);
const all = (node, pred) => node.children.flatMap(child => [...(pred(child) ? [child] : []), ...all(child, pred)]);
const byClass = (node, cls) => all(node, n => has(n, cls));
const one = (node, cls) => { const nodes = byClass(node, cls); assert.equal(nodes.length, 1, cls); return nodes[0]; };
function card(html, order, toggle, withActions = true) {
    const dom = tree(html);
    const c = one(dom, 'management-card');
    const body = one(c, 'management-card-body');
    const footer = one(c, 'management-card-footer');
    assert.equal(body.parent, c);
    assert.equal(footer.parent, c, 'footer is a sibling, not nested in the clickable body');
    assert.ok(c.children.indexOf(footer) > c.children.indexOf(body));
    assert.equal(all(body, n => ['button','input','a','label'].includes(n.tag)).length, 0, 'body has no nested controls');
    const actions = withActions ? one(footer, 'management-card-actions') : null;
    const controls = actions ? all(actions, n => n.tag === 'button' || n.tag === 'input') : [];
    assert.deepEqual(controls.map(n => order.find(cls => has(n, cls))), order, 'business action order');
    for (const button of all(c, n => n.tag === 'button')) {
        assert.equal(button.attrs.type, 'button');
        assert.ok(button.attrs['aria-label']);
        assert.ok(button.attrs.title);
    }
    assert.equal(all(c, n => n.attrs.role === 'button').length, body.attrs.role === 'button' ? 1 : 0);
    if (toggle) {
        assert.equal(controls.at(-1).tag, 'input');
        assert.ok(has(controls.at(-1), toggle));
        assert.ok(controls.at(-1).attrs['aria-label']);
        assert.ok(has(actions.children.at(-1), 'toggle-switch'), 'toggle is last even without edit');
    }
    return {dom, c, body, footer, actions, controls};
}
function render(file, name, args, values, sink) {
    let html;
    const context = run(fn(file, name), {...values, [sink]:{html(value){html = value;}, append(value){html = value;}}});
    context[name](...args);
    return {html, context};
}
const text = 'Long <description> & "quoted"';

test('automation puts schedule and session/run/pause actions outside the editor target', () => {
    const context = run(fn('app-automation.js','actionBtn') + fn('app-automation.js','rowHtml'), {
        SVG_CHAT:'<svg></svg>', SVG_RUN:'<svg></svg>', SVG_EDIT:'<svg></svg>',
        displayTitle:task => task.name, scheduleText:() => 'Every 10 minutes'
    });
    for (const enabled of [true, false]) for (const automation of [true, false]) {
        const html = context.rowHtml({id:'id', name:text, prompt:text, sessionId:'session', enabled, automation});
        const {c, body, footer, actions, controls} = card(html, ['auto-session','auto-trigger','auto-edit','auto-toggle'], 'auto-toggle');
        // explicit edit button replaces whole-card navigation: body is not a button
        assert.equal(body.attrs.role, undefined, 'card body is no longer clickable to edit');
        assert.equal(body.attrs.tabindex, undefined);
        assert.equal(c.attrs['data-session'], 'session');
        one(footer, 'automation-row-schedule');
        one(footer, 'automation-source');
        // toggle-switch expresses state; the standalone status dot is removed
        assert.equal(byClass(c, 'automation-status-dot').length, 0, 'status dot removed; toggle expresses state');
        assert.equal(byClass(c, 'automation-state').length, 0);
        assert.equal(byClass(body, 'automation-source').length, 0, 'source badge moves beside the schedule time');
        // session/trigger/edit are icon-only buttons like agent cards (no text span)
        for (const btn of [controls[0], controls[1], controls[2]]) {
            assert.equal(all(btn, n => n.tag === 'span').length, 0, 'icon-only action button has no text span');
            assert.ok(has(btn, 'settings-action-btn'));
        }
        // pause/resume uses the shared toggle-switch control
        one(actions, 'toggle-switch');
        assert.equal(controls.at(-1).tag, 'input');
        assert.equal(controls.at(-1).attrs.checked !== undefined, enabled, 'toggle reflects enabled state');
        assert.equal(controls.at(-1).attrs['aria-label'], t(enabled ? 'automation.pause' : 'automation.resume'));
        assert.ok(html.includes(escape(text)));
        assert.equal(all(c, n => has(n,'auto-delete')).length, 0);
    }
});

test('agents retain names/scopes, hide/edit/toggle, without whole-card navigation or added delete', () => {
    for (const enabled of [true, false]) {
        const {html} = render('app-settings-agents.js','renderList', [[{name:text, description:text, scope:'workspace', sourceScope:'user', tools:['read','write'], enabled, hidden:true}]], {}, '$list');
        const {c, body, footer, controls} = card(html, ['agents-hide-btn','edit','agents-toggle'], 'agents-toggle');
        assert.equal(body.attrs.role, undefined);
        assert.equal(c.attrs['data-scope'], 'user');
        assert.equal(controls.at(-1).attrs['data-scope'], 'user');
        assert.equal(controls.at(-1).attrs['data-name'], escape(text));
        assert.equal(controls.at(-1).attrs['aria-label'], t(enabled ? 'agents.toggle.disable' : 'agents.toggle.enable'));
        assert.ok(html.includes('read, write'));
        assert.equal(byClass(body,'settings-accent-text').length, 0);
        one(footer,'settings-accent-text');
        assert.equal(byClass(c,'delete').length, 0);
    }
});

test('connectors keep state/errors in body and protocol/scope in footer with view/edit/toggle', () => {
    const {html} = render('app-settings-mcp.js','renderMcpList', [[{name:text, type:'streamable', negotiatedProtocol:'v1', scope:'workspace', enabled:false, description:text, state:'failed', statusMessage:'connection error'}]], {SVG_LIST:'<svg></svg>'}, '$mcpServerList');
    const {c, body, footer, controls} = card(html, ['mcp-view-btn','mcp-edit-btn','mcp-toggle'], 'mcp-toggle');
    // 整卡不再可点击：查看工具列表改由图标按钮触发
    assert.equal(body.attrs.role, undefined, 'mcp card body is no longer clickable');
    assert.equal(body.attrs.tabindex, undefined);
    one(body,'mcp-state-badge'); one(body,'mcp-state-error');
    one(body,'settings-inline-tag'); one(body,'mounts-scope-badge');
    assert.equal(byClass(footer,'settings-inline-tag').length, 0);
    assert.equal(byClass(footer,'mounts-scope-badge').length, 0);
    assert.equal(controls[0].attrs['data-name'], escape(text));
    assert.equal(controls[0].attrs['aria-label'], 'Tool List');
    assert.equal(all(controls[0], n => n.tag === 'span').length, 0, 'view button is icon-only');
    assert.equal(byClass(c,'delete').length, 0);
});

test('system and user mounts preserve view shortcut and only editable mounts have edit', () => {
    for (const system of [false, true]) {
        const {html} = render('app-settings-mounts.js','renderMountsList', [[{alias:'@docs', type:'FILES', path:text, description:text, system, writeable:true, scope:'workspace'}]], {SVG_LIST:'<svg></svg>'}, '$mountsList');
        const {c, body, footer, controls} = card(html, system ? ['mounts-view-btn','mounts-toggle'] : ['mounts-view-btn','mounts-edit-btn','mounts-toggle'], 'mounts-toggle');
        // 整卡不再可点击：查看内容改由图标按钮触发
        assert.equal(body.attrs.role, undefined, 'mount card body is no longer clickable');
        assert.equal(body.attrs.tabindex, undefined);
        assert.equal(c.attrs['data-alias'], '@docs');
        assert.equal(controls.at(-1).attrs['data-alias'], '@docs');
        assert.equal(all(controls[0], n => n.tag === 'span').length, 0, 'view button is icon-only');
        one(body,'mounts-writeable-badge');
        one(body,'mounts-scope-badge');
        assert.equal(byClass(footer,'mounts-writeable-badge').length, 0);
        assert.equal(byClass(c,'delete').length, 0);
    }
});

test('memory card exposes an icon edit button and is no longer clickable as a whole', () => {
    const context = run(fn('app-memory.js','displayName') + fn('app-memory.js','rowHtml'), {SVG_EDIT:'<svg></svg>'});
    const {c, body, footer, actions, controls} = card(context.rowHtml({key:'workspace/a.md', path:text + '.md', description:text, scope:'workspace', time:'2026-01-01'}), ['memory-edit']);
    one(body,'mem-row-preview'); one(body,'mem-scope-badge'); one(body,'management-card-title-badges'); one(footer,'mem-row-time');
    assert.equal(byClass(body,'mem-caret').length, 0, 'memory card header omits the redundant caret icon');
    assert.equal(body.attrs.role, undefined, 'memory card body is no longer clickable');
    assert.equal(body.attrs.tabindex, undefined);
    assert.equal(controls[0].attrs['data-key'], 'workspace/a.md');
    assert.equal(all(controls[0], n => n.tag === 'span').length, 0, 'edit button is icon-only');
    assert.equal(byClass(body,'mem-row-time').length, 0);
    assert.equal(c.attrs['data-key'], 'workspace/a.md');
    assert.equal(byClass(c,'memory-del').length, 0);
});

test('installed skills keep upgrade/delete/toggle data and put path/version only in footer', () => {
    const context = run(fn('app-settings-skill.js','renderInstalledPageHtml'), {
        _installedPageSize:10, _installedKeyword:'skill',
        _installedFilteredGroups:[{alias:'@skills',skills:[{name:'skill', description:text, realPath:text, version:'v2', enabled:false}]}],
        SVG_REFRESH_SM:'<svg></svg>', SVG_DELETE_SM:'<svg></svg>'
    });
    const {c, body, footer, controls} = card(context.renderInstalledPageHtml(1), ['skills-installed-upgrade-btn','skills-installed-delete-btn','skills-installed-toggle'], 'skills-installed-toggle');
    assert.equal(c.attrs['data-real-path'], escape(text));
    assert.equal(controls[0].attrs['data-alias'], '@skills');
    assert.equal(controls[1].attrs['data-skill'], 'skill');
    assert.equal(controls[2].attrs['data-alias-path'], '@skills/skill');
    one(footer,'skill-item-version');
    assert.equal(byClass(body,'skill-item-version').length, 0);
});

test('market install/reinstall menus and append rendering retain closest-card query relationships', () => {
    for (const installed of [false, true]) for (const append of [false, true]) {
        let method;
        let html;
        const context = run(fn('app-settings-skill.js','renderSkillsList'), {
            _currentMarketName:'market', countIcons:() => ({}), isPlaceholderIcon:() => false,
            skillIconHtml:() => '<div class="settings-list-icon">SK</div>', SVG_REFRESH:'<svg></svg>', SVG_DOWNLOAD:'<svg></svg>',
            appendMarketLoadMore(){}, removeMarketLoadMore(){},
            $skillsList:{html(v){method='html'; html=v;},append(v){method='append'; html=v;}}
        });
        context.renderSkillsList([{slug:'skill', displayName:text, description:text, ownerHandle:'owner', version:'v2', url:'https://example.org/skill', installs:20, stars:2}], installed ? {skill:'@skills'} : {}, append);
        const {c, body, footer, controls} = card(html, ['skill-install-btn']);
        assert.equal(method, append ? 'append' : 'html');
        assert.equal(controls[0].attrs['data-slug'], 'skill');
        assert.equal(controls[0].attrs['data-market'], 'market');
        one(footer,'skill-item-meta'); one(footer,'skill-item-detail-link');
        assert.equal(byClass(body,'skill-item-meta').length, 0);
        const wrap = one(footer,'skill-install-wrap');
        assert.equal(controls[0].parent, wrap);
        if (installed) {
            assert.equal(controls[0].attrs['data-mount-alias'], '@skills');
            one(wrap,'skill-reinstall-btn');
        } else {
            assert.equal(one(wrap,'skill-install-dropdown').attrs['data-slug'], 'skill');
        }
        assert.equal(byClass(c,'toggle-switch').length, 0);
        assert.equal(byClass(c,'delete').length, 0);
    }
    const source = read('js/app-settings-skill.js');
    assert.match(source, /var \$item = \$btn\.closest\('\.settings-list-item'\);/);
    assert.match(source, /\$item\.find\('\.management-card-title-badges'\)/);
});

function delegates(file, start, end, listName) {
    const source = read('js/' + file);
    const handlers = [];
    const list = {on(event, selector, handler){handlers.push({event, selector, handler}); return this;}};
    const calls = [];
    const context = run(source.slice(source.indexOf(start), source.indexOf(end, source.indexOf(start))), {
        [listName]:list,
        $:node => ({attr:key => node[key], closest:selector => selector === node.hit ? {length:1} : {length:0, attr:key => node[key]}}),
        mcpEditServer:name => calls.push(['edit',name]), showMcpTools:name => calls.push(['view',name]),
        mountsEditPool:alias => calls.push(['edit',alias]), getMountType:() => 'FILES', loadMountsContent:(alias,type) => calls.push(['view',alias,type])
    });
    return {handlers, calls, context};
}

test('connector and mount cards are no longer whole-card clickable; view/edit buttons act exactly once', () => {
    for (const mounts of [false, true]) {
        const prefix = mounts ? 'mounts' : 'mcp';
        const {handlers, calls} = delegates('app-settings-' + prefix + '.js', mounts ? '    // 池列表事件委托' : '    // MCP 列表事件委托', mounts ? '    // 池内容加载与渲染' : '    // MCP 工具列表查看', mounts ? '$mountsList' : '$mcpServerList');
        const get = (event, selector) => { const h = handlers.find(h => h.event === event && h.selector === selector); return h && h.handler; };
        const item = {'data-name':'server','data-alias':'@docs'};
        let stopped = 0;
        const event = target => ({target, key:'Enter', stopPropagation(){stopped++;}, preventDefault(){}});
        // 整卡与键盘委托均被移除：不再有 whole-item click / body keydown 导航
        assert.equal(get('click', mounts ? '.mounts-pool-item' : '.settings-list-item'), undefined, 'whole-card click delegate removed');
        assert.equal(get('keydown','.management-card-body'), undefined, 'body keyboard delegate removed');
        get('click','.' + prefix + '-view-btn').call(item,event(item));
        assert.equal(calls.length,1); assert.equal(calls[0][0],'view'); assert.equal(stopped,1);
        get('click','.settings-action-btn.edit.' + prefix + '-edit-btn').call(item,event(item));
        assert.equal(calls.length,2); assert.equal(calls[1][0],'edit'); assert.equal(stopped,2);
    }
});

test('memory edit button opens editor once; whole card no longer navigates; editor bindings survive', () => {
    const button = {listeners:{},getAttribute:() => 'key',addEventListener(e,h){this.listeners[e]=h;}};
    const calls = [];
    let stopped = 0;
    const context = run(fn('app-memory.js','bindRows'), {openEditor:key => calls.push(key)});
    context.bindRows({querySelectorAll:selector => selector === '.memory-edit' ? [button] : []});
    button.listeners.click({stopPropagation(){stopped++;}});
    assert.deepEqual(calls,['key']); assert.equal(stopped,1);
    const bind = fn('app-memory.js','bindRows');
    assert.doesNotMatch(bind,/mem-row-head/,'whole-card head navigation removed');
    for (const selector of ['.memory-save','.memory-cancel','.memory-del']) assert.ok(bind.includes(selector));
    const automation = fn('app-automation.js','renderList');
    // 整卡不再点击进入编辑：由显式 .auto-edit 按钮触发 openDetail
    assert.doesNotMatch(automation,/head\.onclick/);
    for (const selector of ['.auto-trigger','.auto-session','.auto-edit']) assert.ok(automation.includes("row.querySelector('" + selector + "').onclick"));
    assert.match(automation,/row\.querySelector\('\.auto-edit'\)\.onclick = function \(e\) \{ e\.stopPropagation\(\); openDetail\(id\); \}/);
    // 暂停 / 恢复开关：通过 change 触发切换，并阻止冒泡以免误开编辑
    assert.match(automation,/var toggle = row\.querySelector\('\.auto-toggle'\);/);
    assert.match(automation,/toggle\.onchange = function/);
    assert.match(automation,/taskRef\(task\)/);
    assert.match(automation,/e\.stopPropagation\(\); api\('POST', '\/web\/tasks\/toggle', ref\)/);
});

test('footer styling is opt-in, wraps narrow cards, retains focus and leaves grid widths intact', () => {
    const css = read('css/app.css');
    const settings = read('css/settings.css');
    assert.match(css,/\.management-card > \.management-card-footer \{[^}]*flex-wrap: wrap;[^}]*margin-top: auto;[^}]*padding-top: 12px;[^}]*border-top: 1px solid var\(--border-color\)/);
    assert.match(css,/\.management-card \.management-card-actions \{[^}]*flex-wrap: wrap;[^}]*justify-content: flex-end;[^}]*margin-left: auto;/);
    assert.match(css,/\.management-card \.toggle-switch input:focus-visible \+ \.toggle-slider \{ outline: 2px solid var\(--accent\)/);
    assert.doesNotMatch(css,/\.automation-row-head \{[^}]*min-height:/);
    assert.doesNotMatch(css,/automation-card-open-hint/);
    assert.match(css,/minmax\(min\(100%, 450px\), 1fr\)/);
    assert.match(css,/minmax\(min\(100%, 370px\), 1fr\)/);
    assert.match(settings,/minmax\(min\(100%, 370px\), 1fr\)/);
    assert.match(settings,/:is\(#agentsList, #mcpServerList, #mountsList, #skillsInstalledList, #skillsList\) > \.management-card \{[^}]*align-items: stretch;/);
    for (const file of fs.readdirSync(path.join(root,'i18n')).filter(f => f.endsWith('.json'))) {
        const locale = JSON.parse(read('i18n/' + file));
        for (const key of ['mcp.toolListTitle','mounts.contentListTitle','centerViewer.edit','memory.editTitle']) assert.ok(locale[key], file + ':' + key);
    }
});
