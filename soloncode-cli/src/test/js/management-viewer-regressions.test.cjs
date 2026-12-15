// Regression contracts for management/file-viewer isolation and lifecycle behavior.
const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const path=require('node:path');
const vm=require('node:vm');
const root=path.resolve(__dirname,'../../main/resources/static');
const read=p=>fs.readFileSync(path.join(root,p),'utf8');

function classList(initial=[]) {
  const values=new Set(initial);
  return {add(...names){names.forEach(n=>values.add(n));},remove(...names){names.forEach(n=>values.delete(n));},contains(n){return values.has(n);},toggle(n,on){if(on===undefined)on=!values.has(n);if(on)values.add(n);else values.delete(n);return on;},values};
}
function button() {
  return {style:{},title:'',innerHTML:'',attributes:{},listeners:{},addEventListener(n,fn){this.listeners[n]=fn;},setAttribute(n,v){this.attributes[n]=v;}};
}

test('management and file/detail surfaces are sibling containers with unique independent controls',()=>{
  const html=read('web.html');
  const centerStart=html.indexOf('<div class="center-viewer" id="centerViewer"');
  const managementStart=html.indexOf('<div class="management-viewer" id="managementViewer"');
  const fileTree=html.indexOf('<!-- File Tree Panel');
  assert.ok(centerStart>=0&&managementStart>centerStart&&fileTree>managementStart);
  const center=html.slice(centerStart,managementStart);
  const management=html.slice(managementStart,fileTree);
  assert.match(center,/id="centerViewerContent"/);
  assert.doesNotMatch(center,/moduleViewHeader|otherViewHeader|managementMemory/);
  assert.match(management,/id="managementViewerContent"/);
  assert.doesNotMatch(management,/center-viewer|centerViewerContent/);
  for(const id of ['managementViewer','managementViewerContent','moduleViewHeader','otherViewHeader','moduleActionStash','moduleViewFullscreen','moduleViewClose','managementMemoryNew','managementMemoryClear','managementMemoryOrganize']) {
    const hits=[...html.matchAll(new RegExp('id="'+id+'"','g'))];
    assert.equal(hits.length,1,'exactly one '+id);
  }
  const other=read('js/app-other.js');
  for(const id of ['otherViewFullscreen','otherViewClose']) assert.equal((other.match(new RegExp('id="'+id+'"','g'))||[]).length,1,'one generated '+id);
  assert.doesNotMatch(html,/centerViewerMem(?:New|Clear|Organize)|centerViewerAutoNew|managementAutoNew/);
  const header=html.slice(html.indexOf('id="moduleViewHeader"'),html.indexOf('id="otherViewHeader"'));
  assert.deepEqual([...header.matchAll(/<button[^>]*id="([^"]+)"/g)].map(m=>m[1]),['moduleViewFullscreen','moduleViewClose']);
  assert.doesNotMatch(read('js/app-automation.js'),/autoNewBtn|managementAutoNew/);
  assert.match(read('js/app-automation.js'),/id="automationAddBtn"[\s\S]*?<svg/);
  const scripts=html.slice(html.indexOf('<script src="/js/app-management.js"'));
  assert.ok(scripts.indexOf('app-management.js')<scripts.indexOf('app-git.js'));
  assert.ok(scripts.indexOf('app-management.js')<scripts.indexOf('app-memory.js'));
  assert.doesNotMatch(read('js/app-automation.js'),/getElementById\('centerViewer(?:Content|Close|Fullscreen)'\)/);
  assert.doesNotMatch(read('js/app-memory.js'),/getElementById\('centerViewer(?:Content|Close|Fullscreen|Mem)/);
  assert.match(read('js/app-git.js'),/window\.prepareCenterViewerForManagement = function \(afterClose\)[\s\S]*?confirmDiscardFileEdit/);
  assert.match(read('js/app-git.js'),/window\.closeCenterViewer = closeCenterViewer/);
});

test('management lifecycle opens/closes modules independently, restores body state, fullscreen and Escape',async()=>{
  const handlers={};
  const body={classList:classList()};
  const viewer={style:{display:'none'},classList:classList(),requestFullscreen(){doc.fullscreenElement=this;handlers.fullscreenchange();return Promise.resolve();}};
  const content={innerHTML:''};
  const automationHeader={style:{display:'none'}};
  const otherHeader={style:{display:'none'}};
  const title={textContent:''};
  const moduleFullscreen=button();
  const moduleClose=button();
  const otherFullscreen=button();
  const otherClose=button();
  const center={style:{display:'none'},classList:classList()};
  const chat={style:{display:'none'},classList:classList(['active'])};
  const welcome={style:{display:'none'}};
  const ids={managementViewer:viewer,managementViewerContent:content,moduleViewHeader:automationHeader,otherViewHeader:otherHeader,moduleViewTitle:title,moduleViewFullscreen:moduleFullscreen,moduleViewClose:moduleClose,centerViewer:center,chatView:chat,newChatView:welcome,otherViewFullscreen:otherFullscreen,otherViewClose:otherClose};
  const doc={body,fullscreenElement:null,exitFullscreen(){this.fullscreenElement=null;handlers.fullscreenchange();return Promise.resolve();},getElementById(id){return ids[id]||null;},addEventListener(n,fn){handlers[n]=fn;},querySelectorAll(selector){return selector==='#moduleViewFullscreen, #otherViewFullscreen'?[moduleFullscreen,otherFullscreen]:[];}};
  const win={};
  const context={document:doc,window:win,console:{warn(){}}};
  vm.createContext(context);vm.runInContext(read('js/app-management.js'),context);
  let ready=0;
  win.ManagementViewer.open('automation','automation',()=>ready++);
  assert.equal(ready,1);assert.equal(viewer.style.display,'flex');assert.ok(viewer.classList.contains('module-view'));assert.equal(otherHeader.style.display,'none');
  assert.equal(center.style.display,'none');assert.ok(body.classList.contains('memory-view-wide'));
  win.ManagementViewer.close('automation');
  assert.equal(viewer.style.display,'none');assert.equal(chat.style.display,'');assert.equal(welcome.style.display,'none');assert.equal(body.classList.contains('memory-active'),false);
  win.ManagementViewer.open('other','',()=>ready++);
  assert.ok(viewer.classList.contains('other-view'));assert.ok(body.classList.contains('other-active'));assert.equal(automationHeader.style.display,'none');
  win.ManagementViewer.close('other');assert.equal(body.classList.contains('other-active'),false);
  win.ManagementViewer.open('automation','automation');
  moduleFullscreen.listeners.click();
  await Promise.resolve();
  assert.equal(doc.fullscreenElement,viewer);
  assert.match(moduleFullscreen.innerHTML,/M4 14h6v6/);
  doc.exitFullscreen();
  assert.equal(doc.fullscreenElement,null);
  handlers.keydown({key:'Escape'});
  assert.equal(win.ManagementViewer.active(),null);assert.equal(viewer.style.display,'none');

  // A pending discard confirmation cannot open management until Git explicitly proceeds.
  let proceed;
  center.style.display='flex';
  win.prepareCenterViewerForManagement=fn=>{proceed=fn;};
  win.ManagementViewer.open('automation','automation',()=>ready++);
  assert.equal(viewer.style.display,'none');
  assert.equal(center.style.display,'flex');
  assert.equal(ready,2,'pending/cancelled confirmation must not render');
  win.closeManagementViewer(); // a file entry or Escape invalidates pending navigation
  proceed();
  assert.equal(win.ManagementViewer.active(),null,'stale confirmation cannot reopen management');
  win.ManagementViewer.open('other','',()=>ready++);
  center.style.display='none'; // simulate Git closing only after discard is accepted
  proceed();
  assert.equal(win.ManagementViewer.active(),'other');
  assert.equal(ready,3);
  let hookCount=0;
  win.ManagementViewer.setCloseHook('other',()=>hookCount++);
  win.closeManagementViewer();
  assert.equal(hookCount,1);
  assert.equal(body.classList.contains('other-active'),false);
});

test('cross-entry guards preserve unsaved file edit instead of silently saving or hiding the diff viewer',()=>{
  const git=read('js/app-git.js');
  const prep=git.slice(git.indexOf('window.prepareCenterViewerForManagement'),git.indexOf('};',git.indexOf('window.prepareCenterViewerForManagement'))+2);
  assert.match(prep,/if \(fileEditorState\)/);
  assert.match(prep,/confirmDiscardFileEdit\(function \(\)/);
  assert.match(prep,/closeCenterViewer\(\)/);
  assert.doesNotMatch(prep,/saveFile|saveCurrent|\.click\(\)/);
  assert.match(git,/window\.closeManagementViewer\(\);\s*document\.body\.classList\.remove\('other-active'\);[\s\S]*?viewerMode = 'diff'/);
  assert.match(git,/centerViewer\.style\.display = 'none';\s*diffViewerActive = false/);
});

test('Other reentry and memory-agent-memory cycles restore original nodes before clearing content',()=>{
  const source=read('js/app-other.js');
  const extract=name=>{
    const match=source.match(new RegExp('    function '+name+'\\([^)]*\\) \\{[\\s\\S]*?\\n    \\}'));
    assert.ok(match,name);return match[0];
  };
  const stash={appendChild(node){node.parent=this;}};
  const settingsBody={appendChild(node){node.parent=this;}};
  const actions={appendChild(node){node.parent=this;}};
  const buttons=Object.fromEntries(['managementMemoryNew','managementMemoryOrganize','managementMemoryClear'].map(id=>[id,{parent:stash,listener:()=>id}]));
  const panel={classList:classList(['module-page']),parent:null};
  const host={set innerHTML(value){
    assert.ok(Object.values(buttons).every(b=>b.parent===stash),'buttons must be stashed before DOM is cleared');
    assert.equal(panel.parent,settingsBody,'settings panel must return before DOM is cleared');
  }};
  let invalidated=0,renders=0;
  const context={activeContent:panel,settingsBody,header:{querySelectorAll:()=>[]},activeTab:'agents',tabOrder:['agents','skills','mcp','mounts','memory'],pendingOptions:null,viewer:{},content:{},manager:{active:()=> 'other'},document:{getElementById:id=>id==='moduleActionStash'?stash:id==='otherPanel'?host:buttons[id]},window:{__settingsModulesReady:true,suspendMemoryView(){invalidated++;},renderMemoryInOther(){renders++;Object.values(buttons).forEach(b=>actions.appendChild(b));}},activateSettingsTab(){context.activeContent=panel;panel.parent=host;panel.classList.add('module-page');},renderShell(){assert.fail('reentry must not rebuild/destroy a live Other shell');}};
  vm.createContext(context);
  vm.runInContext(['restoreContent','restoreButtons','setTab','open'].map(extract).join('\n'),context);
  for(let n=0;n<4;n++){
    context.open('memory');assert.ok(Object.values(buttons).every(b=>b.parent===actions));
    context.setTab('agents');assert.equal(panel.parent,host);
  }
  context.setTab('memory');
  context.restoreContent();context.restoreButtons();
  assert.ok(Object.values(buttons).every(b=>b.parent===stash&&typeof b.listener==='function'));
  assert.equal(panel.parent,settingsBody);
  assert.ok(invalidated>=10);assert.equal(renders,5);
});
