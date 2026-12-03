const fs = require('fs');
const path = require('path');
const vm = require('vm');

const root = __dirname;
const main = fs.readFileSync(path.join(root, 'app/src/main/assets/main.html'), 'utf8');
const runtime = fs.readFileSync(path.join(root, 'app/src/main/assets/assets-local/js/navigation-runtime.js'), 'utf8');
const screensDir = path.join(root, 'app/src/main/assets/screens');
const screens = fs.readdirSync(screensDir).filter(name => name.endsWith('.html'));

function assert(condition, message) {
  if (!condition) throw new Error(message);
}

assert(main.includes('collapseSidebarGroups'), 'Main menu must collapse other screen groups when opening one group');
assert(main.includes('restoreHomeReturnSelection'), 'Main menu must restore the home-return screen selection');
assert(main.includes('current-screen'), 'Main menu must provide a highlighted current screen state');
const restoreSelectionBlock = main.slice(main.indexOf('function restoreHomeReturnSelection'), main.indexOf('function addToRecent'));
assert(!restoreSelectionBlock.includes('openSidebar()'), 'Returning home must not automatically open the sidebar');
assert(main.includes('function focusCurrentScreenInSidebar()'), 'Manual drawer opening must focus and reveal the highlighted screen');
assert(main.includes("scrollIntoView({ block: 'center'"), 'Highlighted screen must be centered in the drawer');
assert(main.includes('max-height: min(70vh, 900px)'), 'Long screen groups must have a scrollable, viewport-bounded expanded area');
assert(main.includes('if (dashboardCache) updateStatsCards(dashboardCache);'), 'Cached dashboard cards must paint before asynchronous startup');
assert(main.includes('showRealNotifications(dashboardCache);'), 'Closing the drawer must restore notification bubbles from the cached snapshot');
assert(main.includes('hideAllBubbles();'), 'Opening the main menu must hide notification bubbles');
assert(main.includes("sidebar && sidebar.classList.contains('open')"), 'Notification queue must stay suppressed while the main menu is open');
assert(runtime.includes('rememberHomeReturnTarget'), 'Shared navigation must persist the screen that requested home');
assert(runtime.includes('station-home-return-target'), 'Home return state must use a stable local-storage key');
assert(runtime.includes('suppressOfflineNotices'), 'Shared navigation must install offline-notice suppression');
assert(runtime.includes('MutationObserver'), 'Offline-notice suppression must cover dynamically-created notices and modals');
assert(runtime.includes("'.offline-banner, #offlineBanner, [data-offline-notice]'"), 'Suppression must use explicit offline-banner markers');
assert(!runtime.includes('OFFLINE_TEXT'), 'Suppression must not inspect arbitrary page text');
assert(!runtime.includes('[role="alert"]') && !runtime.includes('.toast'), 'Generic alerts and toasts must never be suppressed');
assert(!runtime.includes('node.textContent') && !runtime.includes('root.textContent'), 'Page/container text must never be scanned');

const missingRuntime = screens.filter(name => {
  const source = fs.readFileSync(path.join(screensDir, name), 'utf8');
  return !source.includes('navigation-runtime.js');
});
assert(missingRuntime.length === 0, `Screens without shared navigation/offline runtime: ${missingRuntime.join(', ')}`);
new vm.Script(runtime, { filename: 'navigation-runtime.js' });
const inlineScripts = main.split('<script').slice(1)
  .map(part => part.slice(part.indexOf('>') + 1, part.indexOf('</script>')).trim())
  .filter(Boolean);
assert(inlineScripts.length > 0, 'Main dashboard must retain its application script');
inlineScripts.forEach((source, index) => new vm.Script(source, { filename: `main-inline-${index + 1}.js` }));

async function verifyOfflineSuppressionIsScoped() {
  const { JSDOM } = require('jsdom');
  const html = '<!doctype html><html><head><script>var bridgeDocumentation = "AndroidBridge connection lost";</script></head><body>' +
    '<div id="offlineBanner" class="offline-banner show" role="alert">لا يوجد اتصال بالإنترنت؛ يعمل النظام محلياً عبر SQLite</div>' +
    '<div id="criticalAlert" role="alert">فشل ترحيل القيد المحاسبي</div>' +
    '<div id="errorToast" class="toast error">تعذر حفظ الدفعة في SQLite</div>' +
    '<div id="ordinaryText">AndroidBridge connection lost</div><div id="container"></div></body></html>';
  const dom = new JSDOM(html, { url: 'https://station.local/screens/activity-log.html', runScripts: 'outside-only' });
  const window = dom.window;
  window.eval(runtime);
  const tick = () => new Promise(resolve => window.setTimeout(resolve, 0));
  await tick();
  const banner = window.document.getElementById('offlineBanner');
  assert(banner.hidden, 'The explicitly marked offline banner must be hidden');
  assert(banner.style.display === 'none', 'The offline banner must be visually suppressed');
  for (const id of ['criticalAlert', 'errorToast', 'ordinaryText']) {
    const element = window.document.getElementById(id);
    assert(!element.hidden, id + ' must remain visible');
    assert(element.style.display !== 'none', id + ' must not be forcibly hidden');
  }
  assert(!window.document.documentElement.hidden, 'The HTML root must never be hidden');
  assert(!window.document.body.hidden, 'The body must never be hidden');
  assert(window.document.documentElement.style.display !== 'none', 'The HTML root must remain displayable');
  assert(window.document.body.style.display !== 'none', 'The body must remain displayable');
  const wrapper = window.document.createElement('section');
  wrapper.innerHTML = '<div id="dynamicOffline" class="offline-banner" role="alert">غير متصل بالإنترنت</div>' +
    '<div id="dynamicAlert" role="alert">فشل اعتماد فاتورة المورد</div><div id="textOnly">لا يوجد اتصال بالإنترنت</div>';
  window.document.getElementById('container').appendChild(wrapper);
  await tick();
  assert(window.document.getElementById('dynamicOffline').hidden, 'Dynamic explicit offline banners must be hidden');
  assert(!window.document.getElementById('dynamicAlert').hidden, 'Dynamic business alerts must remain visible');
  assert(!window.document.getElementById('textOnly').hidden, 'Offline wording without a marker must not hide an element');
  const promoted = window.document.createElement('div');
  promoted.id = 'promotedNotice';
  promoted.textContent = 'لا يوجد اتصال بالإنترنت';
  window.document.body.appendChild(promoted);
  promoted.classList.add('offline-banner');
  await tick();
  assert(promoted.hidden, 'An element gaining the explicit offline-banner class must be hidden');
  window.close();
}

verifyOfflineSuppressionIsScoped().then(() => {
  console.log(`PASS: navigation and menu contracts verified across ${screens.length} screens.`);
  console.log('PASS: only explicit offline banners are hidden; root, AndroidBridge text, business alerts, and error toasts remain visible.');
}).catch(error => {
  console.error(error);
  process.exitCode = 1;
});
