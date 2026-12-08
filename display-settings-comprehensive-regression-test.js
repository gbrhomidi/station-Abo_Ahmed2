const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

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
assert.match(activity, /sqlite\.beginTransaction\(\)/);
assert.match(activity, /sqlite\.setTransactionSuccessful\(\)/);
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
