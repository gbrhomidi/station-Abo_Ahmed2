const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');
const { JSDOM } = require('jsdom');

const assets = path.join(__dirname, 'app/src/main/assets');
const settings = fs.readFileSync(path.join(assets, 'screens/settings.html'), 'utf8');
const main = fs.readFileSync(path.join(assets, 'main.html'), 'utf8');
const shared = fs.readFileSync(path.join(assets, 'display-schedule.js'), 'utf8');
const activity = fs.readFileSync(path.join(__dirname, 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt'), 'utf8');
const database = fs.readFileSync(path.join(__dirname, 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'), 'utf8');

assert.match(settings, /DISPLAY_IDLE_TIMEOUT_SECONDS[^\n]*bounded-number[^\n]*min:0,max:300/);
assert.match(settings, /DISPLAY_SLEEP_OVERLAY_OPACITY[^\n]*bounded-number[^\n]*min:0,max:100/);
assert.match(settings, /DISPLAY_SESSION_TIMEOUT_SECONDS[^\n]*bounded-number[^\n]*min:30,max:59/);
assert.match(settings, /DISPLAY_DARK_MODE_FROM','ليلي من'/);
assert.match(settings, /DISPLAY_DARK_MODE_TO','ليلي إلى'/);
assert.match(settings, /DISPLAY_FONT_SCALE','نص الواجهة\(%\)'/);
assert.match(settings, /'#00BCD4'/);
assert.match(settings, /'DISPLAY_SLEEP_FONT_SIZE','DISPLAY_SLEEP_TEXT_COLOR'/);
assert.match(settings, /DISPLAY_LOCK_BG_IMAGE.*display-wide/);
assert.match(settings, /result\.verified !== true/);
assert.match(settings, /input\.type = 'text'; input\.inputMode = 'numeric'; input\.pattern = '\[0-9\]\*'/);
assert.doesNotMatch(settings, /input\.type = 'number'; input\.inputMode = 'numeric'/);
assert.match(activity, /sqlite\.beginTransaction\(\)/);
assert.match(activity, /sqlite\.setTransactionSuccessful\(\)/);
assert.match(activity, /validateIntegerRange\("DISPLAY_FONT_SCALE", 80, 150\)/);
assert.match(database, /LEFT JOIN stations st ON st\.id = u\.station_id/);
assert.match(database, /station_name_ar/);
assert.match(main, /id="stationDisplayName"/);
assert.doesNotMatch(main, /<b>محطة أبو أحمد<\/b>/);
assert.match(shared, /now>=a\|\|now<b/);

const pages = [path.join(assets, 'main.html'), ...fs.readdirSync(path.join(assets, 'screens')).filter(name => name.endsWith('.html')).map(name => path.join(assets, 'screens', name))];
for (const page of pages) {
  const text = fs.readFileSync(page, 'utf8');
  const ref = page.endsWith('/main.html') ? 'display-schedule.js' : '../display-schedule.js';
  assert.ok(text.lastIndexOf(`<script src="${ref}"></script>`) < text.lastIndexOf('</body>'), `scheduler must load last in ${page}`);
}

// Execute the real field factory and payload collector in a DOM, not a source-only
// approximation: Android WebView dispatches change when focus leaves a field.
const dom = new JSDOM('<!doctype html><html><body></body></html>');
const activeDisplayDefs = [
  ['DISPLAY_IDLE_TIMEOUT_SECONDS', 'مدة الخمول', 'bounded-number', '0-300', null, { min: 0, max: 300, defaultValue: 300 }],
  ['DISPLAY_SLEEP_TEXT', 'نص التوقف', 'text'],
  ['DISPLAY_SLEEP_IMAGE', 'صورة التوقف', 'text'],
  ['DISPLAY_SLEEP_OVERLAY_OPACITY', 'الشفافية', 'bounded-number', '0-100', null, { min: 0, max: 100, defaultValue: 45 }],
  ['DISPLAY_SLEEP_FONT_SIZE', 'حجم نص التوقف', 'text'],
  ['DISPLAY_SLEEP_TEXT_COLOR', 'لون النص', 'text'],
  ['DISPLAY_SLEEP_SPEED', 'سرعة النص', 'text'],
  ['DISPLAY_SLEEP_CLOCK', 'ساعة التوقف', 'bool'],
  ['DISPLAY_LOCK_ON_IDLE', 'قفل الجلسة', 'bool'],
  ['DISPLAY_SESSION_TIMEOUT_SECONDS', 'مدة الجلسة', 'bounded-number', '30-59', null, { min: 30, max: 59, defaultValue: 30 }],
  ['DISPLAY_SESSION_WARNING_ENABLED', 'تحذير الجلسة', 'bool'],
  ['DISPLAY_LOCK_MESSAGE', 'رسالة القفل', 'text'],
  ['DISPLAY_LOCK_SHOW_USER', 'إظهار المستخدم', 'bool'],
  ['DISPLAY_LOCK_SHOW_CLOCK', 'إظهار الساعة', 'bool'],
  ['DISPLAY_LOCK_BG_IMAGE', 'خلفية القفل', 'text'],
  ['DISPLAY_DARK_MODE_SCHEDULE_ENABLED', 'جدولة الوضع الليلي', 'bool'],
  ['DISPLAY_DARK_MODE_FROM', 'يبدأ الوضع الليلي', 'time'],
  ['DISPLAY_DARK_MODE_TO', 'ينتهي الوضع الليلي', 'time'],
  ['DISPLAY_FONT_SCALE', 'حجم الخط', 'number'],
  ['DISPLAY_REDUCE_MOTION', 'تقليل الحركة', 'bool']
];
const factoryStart = settings.indexOf('    function createField(');
const factoryEnd = settings.indexOf('    // ============================================================\n    // Previews', factoryStart);
const collectorStart = settings.indexOf('    function collectDisplaySettings()');
const collectorEnd = settings.indexOf('    // ============================================================\n    // Load / Save', collectorStart);
const loadValueStart = settings.indexOf('    function displayValueForLoad(');
const validationStart = settings.indexOf('    function validateDisplayInteger(');
const validationEnd = settings.indexOf('    function bridgeCall(', validationStart);
const loadValueEnd = validationStart;
assert.ok(factoryStart >= 0 && factoryEnd > factoryStart, 'createField source must be identifiable');
assert.ok(collectorStart >= 0 && collectorEnd > collectorStart, 'display collector source must be identifiable');
assert.ok(loadValueStart >= 0 && loadValueEnd > loadValueStart, 'display load normalization source must be identifiable');
assert.ok(validationStart >= 0 && validationEnd > validationStart, 'display integer validation source must be identifiable');
const fieldContext = {
  document: dom.window.document,
  displayDefs: activeDisplayDefs,
  isSectionDef: () => false,
  isPreviewDef: () => false,
  syncDisplayExclusivityUI() {},
  applySleepPreviewOverlay() {},
  el: id => dom.window.document.getElementById(id)
};
vm.createContext(fieldContext);
vm.runInContext(`${settings.slice(factoryStart, factoryEnd)}\n${settings.slice(collectorStart, collectorEnd)}\n${settings.slice(loadValueStart, loadValueEnd)}\n${settings.slice(validationStart, validationEnd)}\nglobalThis.renderField = createField;`, fieldContext);
for (const def of activeDisplayDefs) {
  if (def[2] === 'bounded-number') {
    dom.window.document.body.appendChild(fieldContext.renderField(def, 'system'));
  } else {
    const input = dom.window.document.createElement('input');
    input.id = 'setting-' + def[0];
    input.type = def[2] === 'bool' ? 'checkbox' : 'text';
    if (def[2] !== 'bool') input.value = def[0] === 'DISPLAY_FONT_SCALE' ? '100' : def[0] === 'DISPLAY_DARK_MODE_FROM' ? '20:00' : def[0] === 'DISPLAY_DARK_MODE_TO' ? '07:00' : '';
    dom.window.document.body.appendChild(input);
  }
}
assert.equal(fieldContext.displayValueForLoad('DISPLAY_FONT_SCALE', '', true), '100', 'blank persisted font scale must load its documented default');
assert.equal(fieldContext.displayValueForLoad('DISPLAY_IDLE_TIMEOUT_SECONDS', null, false), '300', 'missing idle duration must load its documented default');
assert.equal(fieldContext.displayValueForLoad('DISPLAY_FONT_SCALE', '999', true), '999', 'nonblank invalid persisted values must remain visible for strict validation');
assert.equal(fieldContext.validateDisplayInteger('DISPLAY_IDLE_TIMEOUT_SECONDS', '237', 0, 300), '237');
assert.throws(() => fieldContext.validateDisplayInteger('DISPLAY_IDLE_TIMEOUT_SECONDS', '', 0, 300), /عدداً صحيحاً/);
assert.throws(() => fieldContext.validateDisplayInteger('DISPLAY_FONT_SCALE', '999', 80, 150), /خارج النطاق/);
dom.window.document.getElementById('setting-DISPLAY_FONT_SCALE').value = fieldContext.displayValueForLoad('DISPLAY_FONT_SCALE', '', true);
const idleInput = dom.window.document.getElementById('setting-DISPLAY_IDLE_TIMEOUT_SECONDS');
idleInput.value = '237';
idleInput.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
idleInput.dispatchEvent(new dom.window.Event('change', { bubbles: true }));
idleInput.blur();
assert.equal(idleInput.value, '237', 'valid idle duration must survive focus loss');
idleInput.value = '٢٤٥';
idleInput.dispatchEvent(new dom.window.Event('input', { bubbles: true }));
idleInput.dispatchEvent(new dom.window.Event('change', { bubbles: true }));
assert.equal(idleInput.value, '245', 'Arabic-Indic numerals must normalize without data loss');
const payload = fieldContext.collectDisplaySettings();
assert.equal(payload.DISPLAY_IDLE_TIMEOUT_SECONDS, '245');
assert.equal(payload.DISPLAY_SLEEP_OVERLAY_OPACITY, '45');
assert.equal(payload.DISPLAY_SESSION_TIMEOUT_SECONDS, '30');
assert.equal(payload.DISPLAY_FONT_SCALE, '100', 'blank persisted display values must load and save their documented default');
assert.equal(payload.DISPLAY_LOCK_ON_IDLE, '0');
const nativeAllowedBlock = activity.match(/val allowedKeys = setOf\(([\s\S]*?)\n\s*\)/);
assert.ok(nativeAllowedBlock, 'Android bridge allowlist must be present');
const nativeAllowedKeys = Array.from(nativeAllowedBlock[1].matchAll(/"(DISPLAY_[A-Z_]+)"/g), match => match[1]).sort();
assert.deepEqual(Object.keys(payload).sort(), nativeAllowedKeys, 'the complete display payload must match the native SQLite allowlist');

function runSchedule(settingsMap, hour, minute) {
  const root = { dataset: {}, style: {}, classList: { toggle() {} } };
  const body = { classList: { toggle() {} } };
  const intervals = [];
  const listeners = {};
  class FixedDate { getHours() { return hour; } getMinutes() { return minute; } }
  const bridge = { getAllSystemSettingsMap: () => JSON.stringify({ success: true, data: settingsMap }) };
  const context = {
    AndroidInterface: bridge,
    document: { documentElement: root, body, hidden: false, addEventListener: (name, fn) => { listeners[name] = fn; } },
    window: { AndroidInterface: bridge, addEventListener() {} },
    Date: FixedDate,
    setInterval: fn => { intervals.push(fn); },
    MutationObserver: class { observe() {} },
    console
  };
  vm.runInNewContext(shared, context);
  return { root, intervals, listeners, api: context.window.__displaySchedule };
}

const overnight = runSchedule({ DISPLAY_DARK_MODE_SCHEDULE_ENABLED: '1', DISPLAY_DARK_MODE_FROM: '20:00', DISPLAY_DARK_MODE_TO: '07:00' }, 23, 10);
assert.equal(overnight.root.dataset.theme, 'dark');
assert.equal(overnight.api.isEnabled(), true);
const outsideWindow = runSchedule({ DISPLAY_DARK_MODE_SCHEDULE_ENABLED: '1', DISPLAY_DARK_MODE_FROM: '20:00', DISPLAY_DARK_MODE_TO: '07:00' }, 10, 0);
assert.equal(outsideWindow.root.dataset.theme, 'light');
const sameDay = runSchedule({ DISPLAY_DARK_MODE_SCHEDULE_ENABLED: '1', DISPLAY_DARK_MODE_FROM: '08:00', DISPLAY_DARK_MODE_TO: '18:00' }, 12, 0);
assert.equal(sameDay.root.dataset.theme, 'dark');
console.log(`PASS: comprehensive display regression checks (${pages.length} HTML entry points, SQLite transaction, session station identity, and schedule boundaries)`);
