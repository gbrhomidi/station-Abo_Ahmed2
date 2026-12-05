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
console.log('Authentication, SQLite session-principal and operational-bridge regression: PASS');
