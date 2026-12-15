// Layout structure + behavior regressions. Pixel/scroll assertions live in final3-review.cjs on real HTTP.
const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const root=path.resolve(__dirname,'../../main/resources/static');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');

test('GWork assistant timestamp aligns to the 10px inset used by message text',()=>{
  const css=read('css/message-gwork.css');
  assert.match(css,/\.msg-row\.assistant \.msg-bubble > \.msg-content > \.md-content \{ padding: 2px 10px; \}/);
  assert.match(css,/\.msg-row\.assistant \.msg-time \{ padding-left: 10px; \}/);
});

test('other hub keeps scrollable role=tablist separate from fixed right-side actions',()=>{
  const source=read('js/app-other.js');
  assert.match(source,/<div class="other-nav"><nav class="other-tabs" role="tablist">/);
  assert.match(source,/<\/nav><div class="other-tab-actions" id="otherTabActions">[\s\S]*?otherViewFullscreen[\s\S]*?otherViewClose[\s\S]*?<\/div><\/div>/);
  assert.doesNotMatch(source,/other-tabs-spacer/);
  const css=read('css/app.css');
  assert.match(css,/\.other-tabs\s*\{[^}]*flex: 1 1 0;[^}]*min-width: 0;[^}]*overflow-x: auto;/);
  assert.match(css,/\.other-tab-actions\s*\{[^}]*flex: 0 0 auto;/);
});

test('other navigation click is transient and never persists a sidebar selected state',()=>{
  const source=read('js/app-other.js');
  assert.match(source,/if \(nav\) nav\.addEventListener\('click', function \(\) \{ open\('agents'\); \}\);/);
  assert.doesNotMatch(source,/nav\.classList\.(?:add|remove)\('active'\)/);
  assert.doesNotMatch(source,/automationNav\.classList\.remove\('active'\)/);
  assert.doesNotMatch(read('js/app-automation.js'),/nav\.classList\.add\('active'\)/);
});

test('both module editors have bounded flex hosts and only automation selectors wrap',()=>{
  assert.match(read('js/app-automation.js'),/id="automationDetail" class="automation-detail module-detail-host" style="display:none"/);
  assert.match(read('js/app-memory.js'),/id="memoryDetailContainer" class="module-detail-host" style="display:none"/);
  const css=read('css/app.css');
  assert.match(css,/\.management-viewer\.module-view \.module-surface, \.management-viewer\.other-view \.other-panel\s*\{ display: flex; flex-direction: column; \}/);
  assert.match(css,/\.module-detail-host\s*\{[^}]*display: flex;[^}]*flex: 1 1 0;[^}]*min-height: 0;[^}]*overflow: hidden;/);
  assert.match(css,/\.module-detail-body\s*\{[^}]*min-height: 0;[^}]*overflow-y: auto;/);
  assert.match(css,/\.module-detail-page \.automation-form \.toolbar-left\s*\{[^}]*flex-wrap: wrap;/);
  assert.doesNotMatch(css,/(?:^|\n)\.toolbar-left\s*\{[^}]*flex-wrap: wrap;/);
});

test('management surfaces are flat and only their page owns the responsive content inset',()=>{
  const css=read('css/app.css');
  const html=read('web.html');
  const center=html.slice(html.indexOf('id="centerViewer"'),html.indexOf('id="managementViewer"'));
  const management=html.slice(html.indexOf('id="managementViewer"'),html.indexOf('<!-- File Tree Panel'));
  assert.match(center,/id="centerViewerContent"/);
  assert.doesNotMatch(center,/moduleViewHeader|otherViewHeader|managementMemory/);
  assert.match(management,/id="managementViewerContent"/);
  assert.doesNotMatch(management,/class="center-viewer-content|id="centerViewerContent/);
  for(const id of ['managementMemoryNew','managementMemoryClear','managementMemoryOrganize']) assert.match(management,new RegExp('id="'+id+'"'));
  assert.doesNotMatch(html,/centerViewerMem(New|Clear|Organize)|centerViewerAutoNew/);
  const outer=css.match(/\.management-viewer\.module-view \.module-surface, \.management-viewer\.other-view \.other-panel\s*\{([^}]+)\}/)[1];
  assert.match(outer,/padding: 0;/);
  assert.match(outer,/background: var\(--bg-primary\);/);
  assert.match(outer,/flex: 1;[^}]*min-height: 0;[^}]*overflow: auto;/);
  const pages=[...css.matchAll(/\.module-view \.module-page, \.other-view \.module-page\s*\{([^}]+)\}/g)];
  assert.equal(pages.length,2,'one desktop rule and one narrow override');
  assert.match(pages[0][1],/box-sizing: border-box;/);
  assert.match(pages[0][1],/background: var\(--bg-primary\);[^}]*border-radius: 0;[^}]*margin: 0;[^}]*padding: 24px;/);
  assert.match(pages[1][1],/padding: 14px;/);
  assert.ok(css.lastIndexOf('@media (max-width: 700px)',pages[1].index)>pages[0].index);
  assert.doesNotMatch(css,/\.module-surface, \.other-panel\s*\{/,'no unscoped outer padding');
  assert.doesNotMatch(css,/(?:^|\n)\.module-page\s*\{/,'no unscoped page card/padding');
  assert.match(css,/\.settings-tab-content\.module-page\s*\{[^}]*min-height: 100%;/);
  const other=read('js/app-other.js');
  assert.match(other,/var tabOrder = \['agents', 'skills', 'mcp', 'mounts', 'memory'\]/);
  assert.match(other,/panel\.classList\.add\('active', 'module-page'\)/);
  assert.match(read('js/app-memory.js'),/class="memory-panel module-page"/);
  assert.match(read('js/app-automation.js'),/class="module-surface"><div class="automation-page module-page"/);
});

test('flat management headers use theme surfaces and fine separators without styling generic viewers',()=>{
  const css=read('css/app.css');
  assert.match(css,/\.management-viewer:is\(\.module-view, \.other-view\)\s*\{ background: var\(--bg-primary\); \}/);
  assert.match(css,/\.management-viewer\.module-view \.module-view-header,\s*\.management-viewer\.other-view \.other-view-header\s*\{ background: var\(--bg-primary\); \}/);
  assert.match(css,/\.other-nav\s*\{[^}]*border-bottom: 1px solid var\(--border-color\);/);
  assert.match(css,/\.management-viewer\.module-view \.module-view-actions,\s*\.management-viewer\.other-view \.other-tab-actions\s*\{ border-left: 1px solid var\(--border-color\); padding-left: 8px; \}/);
  assert.match(css,/\.module-view \.module-page \.settings-view-form, \.other-view \.module-page \.settings-view-form\s*\{ animation: settings-slide-in-right 0\.25s ease-out; \}/);
  assert.match(css,/@media \(prefers-reduced-motion: reduce\)\s*\{\s*\.module-view \.module-page \.settings-view-form, \.other-view \.module-page \.settings-view-form\s*\{ animation: none; \}/);
  // Other management panels and actions move back to their exact owners on close/tab changes.
  assert.match(read('js/app-other.js'),/activeContent\.classList\.remove\('module-page'\)/);
  assert.match(read('js/app-other.js'),/settingsBody\.appendChild\(activeContent\)/);
  assert.match(read('js/app-other.js'),/managementMemoryNew.*managementMemoryOrganize.*managementMemoryClear/);
});

test('automation new/cancel/back share toolbar restoration, and save uses the same transition',()=>{
  const source=read('js/app-automation.js');
  function fn(name,args=''){
    const match=source.match(new RegExp('    function '+name+'\\('+args+'\\) \\{[\\s\\S]*?\\n    \\}'));
    assert.ok(match,name);return match[0];
  }
  const classes=new Set();
  const toolbar={style:{display:''}};
  const shell={classList:{add:n=>classes.add(n),remove:n=>classes.delete(n)},querySelector:s=>s==='.module-list-toolbar'?toolbar:null};
  const controls={'.auto-prompt':{focus(){}},'.auto-save':{},'.auto-cancel':{},'.auto-delete':{}};
  const row={querySelector:s=>controls[s]};const back={};
  const page={innerHTML:'',style:{display:'none'},parentElement:shell,querySelector:s=>s==='.automation-row'?row:back};
  const list={style:{display:''}};
  const context={document:{getElementById:id=>({automationDetail:page,autoList:list}[id])},tasks:[{id:'existing',prompt:'existing'}],detailId:null,detailVersion:0,NEW_ID:'__new__',I18n:{t:k=>k},esc:s=>s,displayTitle:t=>t.prompt,formHtml:()=>'<form></form>',populateSelectors(){},bindSchedule(){},bindPromptComplete(){},save(){},removeTask(){}};
  vm.createContext(context);vm.runInContext(fn('openDetail','id')+'\n'+fn('backToList'),context);
  for(const id of ['__new__','existing']){
    context.openDetail(id);
    assert.equal(toolbar.style.display,'none');assert.ok(classes.has('is-detail-view'));assert.equal(page.style.display,'');assert.equal(list.style.display,'none');
    assert.equal(back.onclick,context.backToList);assert.equal(controls['.auto-cancel'].onclick,context.backToList);
    controls['.auto-cancel'].onclick();
    assert.equal(page.style.display,'none');assert.equal(page.innerHTML,'');assert.equal(toolbar.style.display,'');assert.equal(list.style.display,'');assert.equal(classes.size,0);
  }
  const save=source.slice(source.indexOf('    function save('),source.indexOf('    function removeTask('));
  assert.match(save,/backToList\(\);\s*load\(\);/);
});

test('editing uses stable module titles in all locales, not user-defined names',()=>{
  assert.match(read('js/app-automation.js'),/I18n\.t\('automation\.new'\) : I18n\.t\('automation\.editTitle'\)/);
  assert.match(read('js/app-memory.js'),/isNew \? 'memory\.newMemory' : 'memory\.editTitle'/);
  for(const file of fs.readdirSync(path.join(root,'i18n')).filter(f=>f.endsWith('.json'))){
    const locale=JSON.parse(read('i18n/'+file));
    assert.ok(locale['automation.editTitle'],file); assert.ok(locale['memory.editTitle'],file);
  }
  const cn=JSON.parse(read('i18n/zh-CN.json'));
  assert.equal(cn['automation.editTitle'],'编辑自动化任务');
  assert.equal(cn['memory.editTitle'],'编辑长记忆');
});

test('editor footers share agents actions and leave trailing room inside both scroll models',()=>{
  for(const file of ['js/app-automation.js','js/app-memory.js']){
    const source=read(file);
    assert.match(source,/<div class="form-actions form-actions-end">/);
    assert.doesNotMatch(source,/<div class="mem-actions">/);
  }
  const css=read('css/app.css');
  assert.match(css,/\.module-page \.form-actions\s*\{[^}]*align-items: center;[^}]*flex-wrap: wrap;/);
  assert.match(css,/\.module-page \.form-actions :is\(\.btn-primary, \.btn-secondary, \.settings-form-action-btn\)\s*\{[^}]*height: 40px;[^}]*padding: 0 20px;[^}]*border-radius: 8px;/);
  assert.match(css,/\.module-page \.settings-view-form:not\(\.module-detail-page\)::after,\s*\.module-detail-body::after\s*\{[^}]*height: 24px;/);
  assert.match(css,/\.settings-tab-content\.module-page\s*\{ flex-shrink: 0; \}/);
});

test('add tooltips reuse existing locale keys; all 22 packs strip legacy plus without touching icons',()=>{
  const html=read('web.html');
  for(const name of ['agents','skills','mcp','mounts'])assert.match(html,new RegExp('id="'+name+'AddBtn"[^>]*data-i18n-title="'+name+'\\.addBtn"'));
  assert.match(read('js/app-automation.js'),/id="automationAddBtn"[^>]*data-i18n-title="centerViewer.newAutomation"/);
  const context={window:{},document:{readyState:'loading',addEventListener(){}},console,setTimeout,clearTimeout};
  vm.createContext(context);vm.runInContext(read('js/i18n.js'),context);const i18n=context.window.I18n;
  for(const file of fs.readdirSync(path.join(root,'i18n')).filter(f=>f.endsWith('.json'))){
    const locale=file.slice(0,-5);i18n.locale=locale;i18n.messages[locale]=JSON.parse(read('i18n/'+file));
    for(const key of ['agents.addBtn','skills.addBtn','mcp.addBtn','mounts.addBtn','centerViewer.newAutomation']){
      const icon={};const button={icon,title:'',getAttribute:()=>key,classList:{contains:n=>n==='has-icon'}};
      i18n.apply({querySelectorAll:s=>s==='[data-i18n-title]'?[button]:[]});
      assert.ok(button.title,locale+':'+key);assert.notEqual(button.title,key);assert.doesNotMatch(button.title,/^\s*[+＋]/);assert.equal(button.icon,icon);
    }
  }
});
