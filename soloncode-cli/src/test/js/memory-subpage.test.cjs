// Run: node --test soloncode-cli/src/test/js/memory-subpage.test.cjs
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '../../main/resources/static');
const source = fs.readFileSync(path.join(root, 'js/app-memory.js'), 'utf8');
const localeRoot = path.join(root, 'i18n');
const bodyOf = name => {
  const start = source.indexOf('function ' + name + '(');
  assert.notEqual(start, -1, 'function ' + name + ' exists');
  const open = source.indexOf('{', start);
  let depth = 0;
  for (let i = open; i < source.length; i++) {
    if (source[i] === '{') depth++;
    if (source[i] === '}' && --depth === 0) return source.slice(start, i + 1);
  }
  assert.fail('unterminated function ' + name);
};
const invoke = (name, context) => {
  vm.runInNewContext(bodyOf(name) + '\nthis.invoke = ' + name, context);
  return context.invoke;
};

 test('memory rows navigate to an isolated module detail subpage, never render inline forms', () => {
  const row = bodyOf('rowHtml');
  const detail = bodyOf('detailHtml');
  const render = bodyOf('renderList');
  assert.match(row, /mem-row-head/);
  assert.doesNotMatch(row, /editorHtml|mem-row-body/);
  assert.match(render, /html \+= rowHtml\(it\)/);
  assert.doesNotMatch(render, /expandedKey|editorHtml/);
  assert.match(detail, /class="module-detail-page settings-view settings-view-form"/);
  assert.match(detail, /class="module-detail-body"/);
  assert.match(detail, /settings-section-header/);
  assert.match(detail, /settings-title-row/);
  assert.match(detail, /settings-back-btn memory-detail-back/);
  assert.match(detail, /settings-section-title/);
  assert.match(source, /id="memoryListView"/);
  assert.match(source, /id="memoryDetailContainer"/);
});

test('create, back/cancel and toolbar use a persistent shell with independent management action nodes', () => {
  const detailView = bodyOf('showDetailView');
  const listView = bodyOf('showListView');
  const create = bodyOf('startCreate');
  assert.match(bodyOf('ensureShell'), /querySelector\('#memoryModuleShell'\)/);
  assert.match(bodyOf('ensureShell'), /id="memoryRefresh"/);
  assert.match(bodyOf('ensureShell'), /appendChild\(button\)/);
  assert.match(create, /openEditor\(NEW_KEY\)/);
  assert.match(detailView, /listView\.style\.display = 'none'/);
  assert.match(detailView, /module-list-toolbar/);
  assert.match(listView, /activeEditKey = null/);
  assert.match(listView, /detailRequestId\+\+/);
  assert.match(source, /cancelBtn\.addEventListener\('click',[\s\S]*?showListView\(\)/);
});

test('re-entering memory tab rehomes independent action buttons without replacing nodes or listeners', () => {
  const buttons = Object.fromEntries(['managementMemoryNew', 'managementMemoryOrganize', 'managementMemoryClear'].map(id => [id, {parent: null, listener: function () {}}]));
  const actions = {appendChild(button) { button.parent = this; }};
  const shell = {};
  const memoryContent = {
    querySelector(selector) { return selector === '#memoryModuleShell' ? (this.exists ? shell : null) : null; },
    set innerHTML(value) { this.exists = true; }
  };
  const context = {
    memoryContent,
    escapeHtml: value => String(value),
    SVG_REFRESH: '',
    I18n: {t: key => key},
    document: {
      body: {classList: {contains: name => name === 'other-active'}},
      getElementById(id) { return id === 'memoryPageActions' ? actions : buttons[id] || null; }
    }
  };
  const ensureShell = invoke('ensureShell', context);
  ensureShell();
  assert.ok(Object.values(buttons).every(button => button.parent === actions));
  Object.values(buttons).forEach(button => { button.parent = 'shared-header'; });
  ensureShell();
  assert.ok(Object.values(buttons).every(button => button.parent === actions));
  assert.ok(Object.values(buttons).every(button => typeof button.listener === 'function'));
  assert.doesNotMatch(source, /centerViewerMem(?:New|Clear|Organize)/);
});

test('stale detail response is not cached or rendered after its edit target becomes invalid', async () => {
  let resolveFetch;
  let filled = 0;
  const context = {
    detailCache: {}, detailRequestId: 3, activeEditKey: 'item', expandedKey: 'item',
    fetch: () => new Promise(resolve => { resolveFetch = resolve; }),
    encodeURIComponent, fillOpenRow: () => { filled++; }
  };
  invoke('loadDetail', context)('item');
  context.activeEditKey = null;
  context.detailRequestId++;
  resolveFetch({json: () => Promise.resolve({code: 200, data: {content: 'late'}})});
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(context.detailCache.item, undefined);
  assert.equal(filled, 0);
});

const deferred = () => {
  let resolve, reject;
  const promise = new Promise((yes, no) => { resolve = yes; reject = no; });
  return {promise, resolve, reject};
};
const listResponse = name => ({json: () => Promise.resolve({code: 200, data: {enabled: true, groups: [{scope: 'workspace', items: [{key: name, path: name, time: name}]}]}})});

test('only the newest list request can apply success or failure, including out-of-order completion', async () => {
  const requests = [];
  const renders = [];
  const context = {
    memoryListRequestId: 0, memoryList: [], indexGroups: [], memoryEnabled: false,
    fetch: () => { const request = deferred(); requests.push(request); return request.promise; },
    currentFilter: () => '', renderList: () => renders.push(context.memoryList.map(item => item.key)),
    renderIndexNotice() {}, updateBadge() {}
  };
  const load = invoke('loadMemoryList', context);
  load(); load();
  requests[1].resolve(listResponse('newest'));
  await new Promise(resolve => setImmediate(resolve));
  requests[0].resolve(listResponse('stale'));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(Array.from(context.memoryList, item => item.key).join(','), 'newest');
  assert.equal(JSON.stringify(renders), '[["newest"]]');

  load(); load();
  requests[3].resolve(listResponse('current'));
  await new Promise(resolve => setImmediate(resolve));
  requests[2].reject(new Error('obsolete failure'));
  await new Promise(resolve => setImmediate(resolve));
  assert.equal(Array.from(context.memoryList, item => item.key).join(','), 'current');
  assert.equal(JSON.stringify(renders), '[["newest"],["current"]]');
});

test('memory API contracts and existing localized labels are retained', () => {
  for (const endpoint of ['/web/chat/memory/list', '/web/chat/memory/get?key=', '/web/chat/memory/save', '/web/chat/memory/remove', '/web/chat/memory/clear', '/web/chat/memory/reindex']) {
    assert.ok(source.includes(endpoint), 'API endpoint ' + endpoint);
  }
  assert.match(source, /memory\.confirmDelete/);
  assert.match(source, /memory\.confirmClear/);
  assert.match(source, /memory\.scopeGlobal/);
  assert.match(source, /memory\.scopeWorkspace/);
  assert.match(source, /memory\.searchPlaceholder/);
  assert.match(source, /memory\.index\.sync/);
  assert.match(source, /data-i18n-title="common\.back"/);
  assert.doesNotMatch(source, /common\.edit/);
  const locales = fs.readdirSync(localeRoot).filter(file => file.endsWith('.json'));
  assert.equal(locales.length, 22);
  for (const file of locales) {
    const messages = JSON.parse(fs.readFileSync(path.join(localeRoot, file), 'utf8'));
    assert.ok(messages['common.back'], file + ' common.back');
    assert.ok(messages['memory.newMemory'], file + ' memory.newMemory');
  }
});
