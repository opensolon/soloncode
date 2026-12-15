// Run: node --test soloncode-cli/src/test/js/module-ui-contract.test.cjs
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.resolve(__dirname, '../../main/resources/static');
const read = p => fs.readFileSync(path.join(root, p), 'utf8');

test('all six module lists share toolbar/actions and preserve secondary titles', () => {
  const html = read('web.html');
  for (const id of ['agentsListView', 'skillsViewInstalled', 'mountsListView', 'mcpListView']) {
    const start = html.indexOf('id="' + id + '"');
    const header = html.slice(start, html.indexOf('</div>\n', start) + 6);
    assert.match(header, /settings-section-header module-list-toolbar/, id);
  }
  for (const id of ['agentsAddBtn', 'skillsAddBtn', 'mountsAddBtn', 'mcpAddBtn']) {
    const button = html.match(new RegExp('<button[^>]*id="' + id + '"[^>]*>[\\s\\S]*?</button>'))[0];
    assert.match(button, /<svg[^>]*aria-hidden="true"/);
    assert.match(button, /<span data-i18n="[^"]+" data-i18n-strip-plus>/);
    assert.doesNotMatch(button.split('>')[0], /data-i18n=/);
  }
  for (const file of ['js/app-memory.js', 'js/app-automation.js']) {
    const script = read(file);
    assert.match(script, /module-list-toolbar/);
    assert.match(script, /module-list-actions/);
  }
  const css = read('css/app.css');
  assert.match(css, /\.module-page \.module-list-toolbar > div:first-child > \.settings-section-title \{ display: none; \}/);
  assert.doesNotMatch(css, /body\.other-active .*\.settings-section-header > div:first-child > \.settings-section-title/);
  assert.doesNotMatch(css, /body\.other-active \.mem-page-actions/);
  assert.match(css, /\.module-list-actions \.center-viewer-action-btn > svg \{ width: 14px; height: 14px;/);
});

test('22 locale packs retain labels without duplicate plus; I18n.apply touches only the label', () => {
  // Load the real I18n implementation without starting its network-backed initialization.
  const context = {window:{}, document:{readyState:'loading', addEventListener() {}}, console, setTimeout, clearTimeout};
  vm.createContext(context);
  vm.runInContext(read('js/i18n.js'), context);
  const i18n = context.window.I18n;
  const locales = fs.readdirSync(path.join(root, 'i18n')).filter(f => f.endsWith('.json'));
  assert.equal(locales.length, 22);
  for (const file of locales) {
    const locale = file.replace('.json', '');
    i18n.messages[locale] = JSON.parse(read('i18n/' + file));
    i18n.locale = locale;
    for (const key of ['agents.addBtn','skills.addBtn','mounts.addBtn','mcp.addBtn','centerViewer.newAutomation','memory.subtitle','common.refresh']) {
      assert.notEqual(i18n.t(key), key, locale + ':' + key);
      const label = {textContent:'', getAttribute:() => key, hasAttribute:n => n === 'data-i18n-strip-plus'};
      const icon = {untouched:true};
      const button = {icon, label};
      i18n.apply({querySelectorAll:s => s === '[data-i18n]' ? [label] : []});
      assert.ok(label.textContent.trim(), locale + ':' + key);
      assert.doesNotMatch(label.textContent, /^\s*[+＋]/, locale + ':' + key);
      assert.equal(button.icon, icon);
    }
  }
});
