const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const root = path.join(__dirname, '../..');
const js = fs.readFileSync(path.join(root, 'ui/workbench.js'), 'utf8');
const html = fs.readFileSync(path.join(root, 'ui/index.html'), 'utf8');
const state = fs.readFileSync(path.join(root, 'android/src/com/petitpad/gamepad/PadState.java'), 'utf8');

function slice(start, end) {
  const first = js.indexOf(start);
  const last = js.indexOf(end, first + start.length);
  assert(first >= 0 && last > first);
  return js.slice(first, last);
}

function rig() {
  const elements = new Map();
  const ctx = vm.createContext({
    capture: {actionId: 'use_tool', prevButtons: new Set(), waitingClear: false},
    workbenchApi: {isAndroid: true},
    bindings: {},
    actionsCatalog: [],
    renderChordHtml: chord => chord,
    effectiveBuildBindings: () => ({}),
    document: {getElementById(id) {
      if (!elements.has(id)) elements.set(id, {});
      return elements.get(id);
    }},
  });
  vm.runInContext(slice('function bindingIdentity(', 'function sharersOf(') +
    slice('function stepCaptureFromGamepad(', 'async function saveCapture(') +
    slice('const LAYOUT_NOTES = ', 'function renderSwipeSelects('), ctx);
  return {ctx, elements};
}

function draft(snapshots) {
  const {ctx} = rig();
  for (const buttons of snapshots) ctx.stepCaptureFromGamepad(buttons);
  return ctx.capture.draft;
}

assert.equal(draft([['r2'], ['west']]), 'r2');
assert.equal(draft([['dpad_left', 'l1']]), null);
assert.equal(draft([['dpad_left', 'l1'], [], ['l1'], ['dpad_left', 'l1']]), 'l1+dpad_left');
assert.equal(draft([['l1'], ['l1', 'dpad_left']]), 'l1+dpad_left');
assert.equal(draft([['r2'], []]), 'r2');
console.log('PASS Android ordered capture, simultaneous retry and single key');

{
  const {ctx, elements} = rig();
  ctx.capture.draft = 'l1+dpad_left';
  ctx.bindings.lomi_trace = 'dpad_left+l1';
  ctx.actionsCatalog.push({id: 'lomi_trace', name: '络米足迹'});
  ctx.updateCaptureUI();
  assert.match(elements.get('captureConflict').textContent, /解除「络米足迹」的现有绑定/u);
  assert(state.includes('identity.equals(PadChordResolver.bindingIdentity(entry.getValue()))'));
  console.log('PASS Android reversed-pair replacement notice');
}

{
  const {ctx, elements} = rig();
  ctx.bindings = {map: 'dpad_up', emote: 'dpad_left', show_mouse: 'r3'};
  ctx.actionsCatalog = [{id: 'map', name: '地图', mode: 'tap'},
    {id: 'emote', name: '表情', mode: 'tap'}, {id: 'show_mouse', name: '显示鼠标', mode: 'tap'}];
  ctx.renderLayoutTable();
  const rows = elements.get('layoutTableBody').innerHTML;
  assert(!rows.includes('长按'));
  assert(rows.includes('dpad_left') && rows.includes('点按') && rows.includes('切换') && rows.includes('右杆滑动'));
  assert(html.includes('id="desktopLayoutGuide"'));
  assert(js.includes('for(const id of ["desktopLayoutGuide", "layoutOriginalKey", "buildSection"])'));
  console.log('PASS Android live key table and desktop sections');
}
