// Run: node --test soloncode-cli/src/test/js/automation-subpage.test.cjs
const {test} = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const root = path.resolve(__dirname, '../../main/resources/static');
const source = fs.readFileSync(path.join(root, 'js/app-automation.js'), 'utf8');
const readLocale = locale => JSON.parse(fs.readFileSync(path.join(root, 'i18n', locale + '.json'), 'utf8'));

function section(start, end) {
  const from = source.indexOf(start);
  const to = source.indexOf(end, from + start.length);
  assert.notEqual(from, -1, 'missing section: ' + start);
  assert.notEqual(to, -1, 'missing section end: ' + end);
  return source.slice(from, to);
}

test('automation list rows navigate to a separate module detail page, never inline an editor', () => {
  const rowHtml = section('    function rowHtml(t)', '    function renderList()');
  assert.doesNotMatch(rowHtml, /formHtml\s*\(/);
  assert.match(rowHtml, /automation-row-head/);

  const list = section('    function renderList()', '    function openDetail(id)');
  // 整卡不再点击进入编辑，改由显式 .auto-edit 图标按钮触发 openDetail
  assert.doesNotMatch(list, /head\.onclick/);
  assert.match(list, /\.auto-edit'\)\.onclick = function \(e\) \{ e\.stopPropagation\(\); openDetail\(id\); \}/);
  assert.match(list, /\.auto-toggle/);
  assert.match(list, /\.auto-trigger/);
  assert.match(list, /\.auto-session/);

  const detail = section('    function openDetail(id)', '    function backToList()');
  assert.match(detail, /settings-view settings-view-form module-detail-page/);
  assert.match(detail, /settings-section-header/);
  assert.match(detail, /settings-title-row/);
  assert.match(detail, /settings-back-btn/);
  assert.match(detail, /settings-section-title/);
  assert.match(detail, /module-detail-body/);
  assert.match(detail, /populateSelectors\(row, task, generation\)/);
  assert.match(detail, /bindSchedule\(row, task\)/);
  assert.match(detail, /bindPromptComplete\(row\)/);
  assert.match(detail, /data-automation-back/);
  assert.match(section('    function render()', '    function displayTitle(t)'), /automationAddBtn/);
  assert.match(section('    function render()', '    function displayTitle(t)'), /openDetail\(NEW_ID\)/);
});

test('save/delete return to the list and stale detail callbacks cannot mutate a later view', () => {
  const save = section('    function save(row, id, generation)', '    function removeTask(t, generation)');
  assert.match(save, /\/web\/tasks\/create/);
  assert.match(save, /\/web\/tasks\/update/);
  assert.match(save, /generation !== detailVersion \|\| detailId !== id/);
  assert.match(save, /backToList\(\)/);
  assert.match(save, /load\(\)/);
  const remove = section('    function removeTask(t, generation)', '    function populateSelectors(row, t, generation)');
  assert.match(remove, /\/web\/tasks\/delete/);
  assert.match(remove, /backToList\(\)/);
  assert.match(remove, /generation !== detailVersion/);

  const selectors = section('    function populateSelectors(row, t, generation)', '    function showSession(sessionId)');
  assert.match(selectors, /generation === detailVersion/);
  assert.match(selectors, /row\.isConnected/);
});

test('existing automation features and reusable locale keys remain available', () => {
  for (const feature of [
    'automation.viewSession', 'automation.trigger', 'automation.pause', 'automation.resume', 'automation.editTitle',
    'common.save', 'common.cancel', 'auto-schedule-select', 'auto-prompt',
    "bindSel(row, 'agent'", "bindSel(row, 'model'", "bindMulti(row, 'skills'", "bindMulti(row, 'mcps'",
    '/web/tasks/toggle', '/web/tasks/trigger', '/web/tasks/list?type=AUTOMATION'
  ]) assert.ok(source.includes(feature), 'missing preserved automation feature: ' + feature);

  const locales = fs.readdirSync(path.join(root, 'i18n')).filter(name => name.endsWith('.json'));
  assert.ok(locales.length > 0);
  for (const file of locales) {
    const locale = JSON.parse(fs.readFileSync(path.join(root, 'i18n', file), 'utf8'));
    for (const key of ['automation.new', 'centerViewer.newAutomation', 'agents.edit', 'common.back', 'common.cancel']) {
      assert.ok(locale[key], file + ' missing ' + key);
    }
  }
});
