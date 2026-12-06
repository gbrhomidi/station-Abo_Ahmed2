'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const main = fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt', 'utf8');
const db = fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt', 'utf8');
assert.match(db, /fun getActiveSessionUserId\(token: String\): Long\?/);
assert.match(db, /JOIN users u ON u\.id = s\.user_id[\s\S]*?u\.status = 'active'[\s\S]*?u\.is_deleted = 0/);
assert.match(db, /fun getSessionOwnerUserId\(sessionId: Long\): Long\?/);
assert.match(db, /fun validateSession\(token: String\): Boolean = getActiveSessionUserId\(token\) != null/);
assert.match(main, /private fun requireAuthenticatedSessionUserId\(\): Long\?/);
assert.match(main, /activity\.currentUserId != sessionUserId/);
assert.match(main, /val sessionId = db\.createUserSession\(userId, token, expiresAt\)[\s\S]*?if \(sessionId <= 0L\)/);
const userData = main.slice(main.indexOf('fun getUserData(username: String)'), main.indexOf('// ============================================================\n        // 2. الذكاء الاصطناعي'));
assert.match(userData, /requireAuthenticatedSessionUserId\(\)/);
assert.match(userData, /db\.hasPermission\(actorId, "users\.read"\)/);
const sessions = main.slice(main.indexOf('fun getUserSessions(userId: Long)'), main.indexOf('fun getUserActivityLog'));
assert.match(sessions, /requireAuthenticatedSessionUserId\(\)/);
assert.match(sessions, /db\.hasPermission\(actorId, "users\.read"\)/);
assert.match(sessions, /db\.hasPermission\(actorId, "users\.update"\)/);

// Shared operational entry points must derive their principal from an active SQLite session.
assert.match(main, /private fun requireBridgeSessionUserId\(\): Long[\s\S]*?requireAuthenticatedSessionUserId\(\)/);
const scoped = main.slice(main.indexOf('private fun operationalScopedJson'), main.indexOf('private fun operationalList'));
assert.match(scoped, /requireBridgeSessionUserId\(\)/);
assert.match(scoped, /put\("created_by", actorId\)/);
const permissionGate = main.slice(main.indexOf('private fun checkPermission'), main.indexOf('Dedicated permission gate for pricing tables'));
assert.match(permissionGate, /requireAuthenticatedSessionUserId\(\)/);
for (const name of ['operationalDelete', 'operationalRestore', 'operationalResolve']) {
  const start = main.indexOf('private fun ' + name + '(');
  assert.notEqual(start, -1, name + ' helper exists');
  const end = main.indexOf('\n        }', start);
  assert.notEqual(end, -1, name + ' helper ends');
  assert.match(main.slice(start, end), /requireBridgeSessionUserId\(\)/, name + ' requires a valid SQLite session');
}
const fuelSalesAsync = main.slice(main.indexOf('fun executeFuelSalesAsync('), main.indexOf('fun getStartupState()'));
assert.match(fuelSalesAsync, /requireAuthenticatedSessionUserId\(\)/);
assert.match(fuelSalesAsync, /requireCurrentStationId\(helper, sessionUserId\)/);
for (const name of ['getOpenShiftForManagement', 'closeOpenShiftForManagement']) {
  const start = main.indexOf('fun ' + name + '(');
  assert.notEqual(start, -1, name + ' bridge exists');
  const end = main.indexOf('\n        }', start);
  assert.notEqual(end, -1, name + ' bridge ends');
  const body = main.slice(start, end);
  assert.match(body, /requireBridgeSessionUserId\(\)/, name + ' requires a valid SQLite session');
  assert.doesNotMatch(body, /activity\.currentUserId/, name + ' must not trust cached Activity identity');
}

 
// Sensitive bridge reads and native map entry points must use the active SQLite
// session principal, never a cached Activity identity.
function bridgeMethodBody(name) {
  const start = main.indexOf('fun ' + name + '(');
  assert.notEqual(start, -1, name + ' bridge exists');
  const end = main.indexOf('\n        @JavascriptInterface', start);
  return main.slice(start, end < 0 ? main.length : end);
}
for (const name of ['loadSettingsPanel', 'openNativeMapPicker', 'calculateStationRoute', 'getDashboardStats', 'getCurrentStationProfile']) {
  assert.match(bridgeMethodBody(name), /requireAuthenticatedSessionUserId\(\)/, name + ' requires an active SQLite session');
}
assert.match(bridgeMethodBody('getDashboardStats'), /requireCurrentStationId\(db, sessionUserId\)/);
assert.doesNotMatch(bridgeMethodBody('getDashboardStats'), /getActivity\(\)\?\.currentUserId/);
assert.match(bridgeMethodBody('getCurrentStationProfile'), /getCurrentStationProfile\(sessionUserId\)/);
assert.doesNotMatch(bridgeMethodBody('getCurrentStationProfile'), /activity\.currentUserId/);
const browserStart = main.indexOf('private fun databaseBrowserAccessError');
const browserEnd = main.indexOf('\n        }', browserStart);
assert.match(main.slice(browserStart, browserEnd), /requireAuthenticatedSessionUserId\(\)/, 'debug database browser requires an active SQLite session');


const iamReadMethods = ["getStations","getRoles","getGroups","getPermissions","getScreens","getModules","getScreenPermissions","getScreenPermissionIds","getGrantedPermissions","getUserActivityLog","getDelegatedPermissions"];
const iamWriteMethods = ["addGroup","updateGroup","deleteGroup","addPermission","updatePermission","deletePermission","addScreen","updateScreen","deleteScreen","grantScreenPermissionsBatch","revokeScreenPermissionsBatch","grantUserPermission","grantUserPermissionsBatch","revokeUserPermissionsBatch","revokeUserPermission","grantDelegatedPermission","grantDelegatedPermissionsBatch","revokeDelegatedPermissionsBatch","revokeDelegatedPermission"];
function iamMethodBody(name) {
  const start = main.indexOf('fun ' + name + '(');
  assert.notEqual(start, -1, name + ' IAM bridge exists');
  const end = main.indexOf('\n        @JavascriptInterface', start);
  return main.slice(start, end < 0 ? main.length : end);
}
for (const name of iamReadMethods) assert.match(iamMethodBody(name), /requireIamBridgePermission\("settings\.read"\)/, name + ' requires settings.read');
for (const name of iamWriteMethods) assert.match(iamMethodBody(name), /requireIamBridgePermission\("settings\.update"\)/, name + ' requires settings.update');
for (const name of ['grantScreenPermissionsBatch', 'grantUserPermission', 'grantUserPermissionsBatch']) {
  assert.match(iamMethodBody(name), /data\.put\("granted_by", requireAuthenticatedSessionUserId\(\)/, name + ' derives grantor from session');
  assert.doesNotMatch(iamMethodBody(name), /getActivity\(\)\?\.currentUserId/, name + ' rejects cached identity');
}
for (const name of ['grantDelegatedPermission', 'grantDelegatedPermissionsBatch']) {
  assert.match(iamMethodBody(name), /requireAuthenticatedSessionUserId\(\)/, name + ' derives delegator from session');
  assert.doesNotMatch(iamMethodBody(name), /getActivity\(\)\?\.currentUserId/, name + ' rejects cached identity');
}

console.log('Authentication, SQLite session-principal, IAM permissions and operational-bridge regression: PASS');
