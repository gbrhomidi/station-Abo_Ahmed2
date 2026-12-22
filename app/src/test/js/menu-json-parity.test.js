'use strict';

const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const vm = require('node:vm');

const root = path.resolve(__dirname, '../../../..');
const mainPath = path.join(root, 'app/src/main/assets/main.html');
const screensPath = path.join(root, 'app/src/main/assets/screens/screens.html');
const menuPath = path.join(root, 'app/src/main/assets/assets-local/menu.json');

const main = fs.readFileSync(mainPath, 'utf8');
const screens = fs.readFileSync(screensPath, 'utf8');
const menuJson = JSON.parse(fs.readFileSync(menuPath, 'utf8'));

const sidebarMatch = main.match(/const fallbackSidebarData\s*=\s*(\[[\s\S]*?\]);\s*const fallbackRouteMap\s*=/);
const routeMatch = main.match(/const fallbackRouteMap\s*=\s*(\{[\s\S]*?\});\s*async function loadMenuData/);
assert.ok(sidebarMatch, 'fallbackSidebarData declaration must exist');
assert.ok(routeMatch, 'fallbackRouteMap declaration must exist');

const fallbackMenu = vm.runInNewContext('(' + sidebarMatch[1] + ')');
const fallbackRoutes = vm.runInNewContext('(' + routeMatch[1] + ')');

assert.deepStrictEqual(menuJson.menu, JSON.parse(JSON.stringify(fallbackMenu)),
  'menu.json must exactly mirror main.html fallbackSidebarData');
assert.deepStrictEqual(menuJson.routes, JSON.parse(JSON.stringify(fallbackRoutes)),
  'menu.json must exactly mirror main.html fallbackRouteMap');
assert.equal(menuJson.menu.length, 17, 'canonical module count must remain 17');
assert.equal(new Set(menuJson.menu.map(item => item.id)).size, 17,
  'module identifiers must be unique');
assert.ok(menuJson.menu.every(item => typeof item.label === 'string' && item.label.trim()),
  'every module must have its authoritative Arabic label');
assert.ok(menuJson.menu.every(item => Array.isArray(item.children)),
  'every module must define its navigation children');

const screenNameCalls = (screens.match(/getScreenDisplayName\(/g) || []).length;
assert.ok(screenNameCalls >= 7, 'screen display helper must be used across the admin UI');
assert.match(screens, /function getScreenDisplayName\(screen\)/);
assert.match(screens, /function getModuleDisplayName\(module\)/);
assert.match(screens, /function populateModuleSelects\(target = 'both'/);
assert.match(screens, /id="modalScreenNameAr"/);
assert.match(screens, /target === 'add'/);
assert.match(screens, /target === 'edit'/);


const databaseHelper = fs.readFileSync(path.join(root,
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'), 'utf8');
const mainActivity = fs.readFileSync(path.join(root,
  'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt'), 'utf8');

assert.match(databaseHelper, /const val VERSION = 92/);
assert.match(databaseHelper, /91 -> migrateV91ToV92\(db\)/);
assert.match(databaseHelper, /fun getScreens\(\): JSONArray/);
assert.match(databaseHelper, /fun getModules\(\): JSONArray/);
assert.match(databaseHelper, /fun addScreen\(data: JSONObject\): Long/);
assert.match(databaseHelper, /fun updateScreen\(id: Long, data: JSONObject\): Int/);
assert.match(mainActivity, /@JavascriptInterface\s+fun getScreens\(\): String/);
assert.match(mainActivity, /@JavascriptInterface\s+fun getModules\(\): String/);

console.log('PASS: menu.json matches the 17-module navigation fallback and screens admin display contracts.');
