// Layout structure + behavior regressions. Pixel/scroll assertions live in final3-review.cjs on real HTTP.
const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const root=path.resolve(__dirname,'../../main/resources/static');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');

test('other hub keeps scrollable role=tablist separate from fixed right-side actions',()=>{
  const source=read('js/app-other.js');
  assert.match(source,/<div class="other-nav"><nav class="other-tabs" role="tablist">/);
  assert.match(source,/<\/nav><div class="other-tab-actions" id="otherTabActions"><\/div><\/div>/);
  assert.doesNotMatch(source,/other-tabs-spacer/);
  const css=read('css/app.css');
  assert.match(css,/\.other-tabs\s*\{[^}]*flex: 1 1 0;[^}]*min-width: 0;[^}]*overflow-x: auto;/);
  assert.match(css,/\.other-tab-actions\s*\{[^}]*flex: 0 0 auto;/);
});

test('both module editors have bounded flex hosts and only automation selectors wrap',()=>{
  assert.match(read('js/app-automation.js'),/id="automationDetail" class="automation-detail module-detail-host" style="display:none"/);
  assert.match(read('js/app-memory.js'),/id="memoryDetailContainer" class="module-detail-host" style="display:none"/);
  const css=read('css/app.css');
  assert.match(css,/\.module-surface, \.other-panel\s*\{ display: flex; flex-direction: column; \}/);
  assert.match(css,/\.module-detail-host\s*\{[^}]*display: flex;[^}]*flex: 1 1 0;[^}]*min-height: 0;[^}]*overflow: hidden;/);
  assert.match(css,/\.module-detail-body\s*\{[^}]*min-height: 0;[^}]*overflow-y: auto;/);
  assert.match(css,/\.module-detail-page \.automation-form \.toolbar-left\s*\{[^}]*flex-wrap: wrap;/);
  assert.doesNotMatch(css,/(?:^|\n)\.toolbar-left\s*\{[^}]*flex-wrap: wrap;/);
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
