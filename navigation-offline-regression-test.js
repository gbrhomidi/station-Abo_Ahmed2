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
assert(main.includes('hideAllBubbles();'), 'Opening the main menu must hide notification bubbles');
assert(main.includes("sidebar && sidebar.classList.contains('open')"), 'Notification queue must stay suppressed while the main menu is open');
assert(runtime.includes('rememberHomeReturnTarget'), 'Shared navigation must persist the screen that requested home');
assert(runtime.includes('station-home-return-target'), 'Home return state must use a stable local-storage key');
assert(runtime.includes('suppressOfflineNotices'), 'Shared navigation must install offline-notice suppression');
assert(runtime.includes('MutationObserver'), 'Offline-notice suppression must cover dynamically-created notices and modals');
assert(runtime.includes('لا\\s*يوجد\\s*اتصال'), 'Offline suppression must match the reported Arabic notice');

const missingRuntime = screens.filter(name => {
  const source = fs.readFileSync(path.join(screensDir, name), 'utf8');
  return !source.includes('navigation-runtime.js');
});
assert(missingRuntime.length === 0, `Screens without shared navigation/offline runtime: ${missingRuntime.join(', ')}`);
new vm.Script(runtime, { filename: 'navigation-runtime.js' });
console.log(`PASS: navigation, home-return highlighting, menu collapse, bubble suppression, and offline notice suppression covered across ${screens.length} screens.`);
