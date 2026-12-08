'use strict';
const fs = require('fs');
const assert = require('assert');
const html = fs.readFileSync('app/src/main/assets/screens/employees.html','utf8');
assert.match(html,/getDriverRecords/,'employee screen must load station-scoped driver records');
assert.match(html,/state\.drivers\.filter/,'driver records must be merged into employee listing');
assert.match(html,/__driverRecord:true/,'driver-only rows must retain source identity');
assert.match(html,/data-employee-view="table"/,'table view control is required');
assert.match(html,/data-employee-view="tree"/,'tree view control is required');
assert.match(html,/data-employee-view="cards"/,'card view control is required');
assert.match(html,/state\.viewMode === 'table'/,'table mode must render table markup');
assert.match(html,/state\.viewMode === 'tree'/,'tree mode must render department groups');
assert.match(html,/employee-table/,'table mode must have a semantic table');
const reportOpen=html.slice(html.indexOf('function openReport()'),html.indexOf('async function generateReport()'));
assert.match(reportOpen,/\$\('reportFrom'\)\.value\s*=\s*'';/,'report defaults to all historical data instead of only records from today');
assert.match(reportOpen,/\$\('reportTo'\)\.value\s*=\s*today\(\);/,'report default still ends at today');
assert.match(html,/employee-tree-group/,'tree mode must have grouped tree nodes');
assert.match(html,/left:8px!important/,'header actions must be pinned to physical left edge with even inset');
assert.match(html,/right:auto!important/,'header actions must not be positioned on right edge');
console.log('Employee management integration contract: PASS');
const nav = fs.readFileSync('app/src/main/assets/assets-local/js/navigation-runtime.js','utf8');
for (const page of ['attendance.html','whitelist.html','payroll.html','documents.html','contracts.html','employee-payments.html']) {
  assert.ok(html.includes('data-screen="'+page+'?returnTo=employees"'), page+' must carry employee return context');
}
assert.match(nav,/params\.get\('returnTo'\) === 'employees'/,'home navigation must honor only the explicit employees return target');
assert.match(nav,/new URL\('employees\.html', window\.location\.href\)/,'employee return must resolve within the current screens directory');
assert.match(nav,/new URL\('\.\.\/main\.html', window\.location\.href\)/,'default home must remain the main dashboard');

const kotlin=fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt','utf8');
const database=fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt','utf8');
// nav was declared above; reuse the same source string.
assert.doesNotMatch(html,/<section class=\"performance-panel\"/,'performance panel must not remain below employee list');
assert.match(html,/getEmployeePerformance/,'saved evaluations must load from SQLite');
assert.match(html,/performanceRecords/,'evaluation rows must be stored in screen state');
assert.match(html,/performanceManagerModal/,'performance manager must use a modal');
assert.match(html,/performanceEmployeeSelect/,'new performance review must select a real employee');
assert.match(html,/performanceEmployeeSelect'\)\?\.value/,'empty employee selection must not dereference a missing selector');
assert.match(html,/reviewKey\(row\)/,'employee and driver review IDs must use distinct typed keys');
assert.match(html,/subject_type:subjectType/,'review writes must persist the selected subject type');
assert.match(html,/driver_id/,'driver review writes must use driver_id rather than employees.id');
assert.match(html,/aria-label=\"رجوع\"/,'performance manager must have a top back button');
assert.match(html,/employee_performance/,'employee performance remains in its existing SQLite table');
assert.match(database,/driver_performance/,'driver performance uses a separate SQLite table');
assert.match(database,/const val VERSION = 85/,'driver performance schema is migrated additively');
assert.match(database,/84 -> ensureDriverPerformanceSchema/,'existing V84 databases receive the additive migration');
assert.match(html,/editPerformanceReview/,'saved evaluations must be editable');
assert.match(html,/exportPerformanceCSV/,'evaluations must export CSV');
assert.match(html,/printPerformance/,'evaluations must be printable');
assert.match(html,/performanceSearch/,'evaluations must be searchable');
assert.match(html,/pickEmployeeImage/,'employee documents must open native file picker');
assert.match(html,/employee_photo/);assert.match(html,/employee_contract/);assert.match(html,/employee_identity/);
assert.match(html,/getStationFilePreviewDataUrl/,'saved SAF URIs must support preview restoration');
assert.match(html,/hydrateEmployeePhotoCards/,'employee cards must show stored photos');
assert.match(kotlin,/normalized == \"employee_photo\"/);assert.match(kotlin,/normalized == \"employee_contract\"/);assert.match(kotlin,/normalized == \"employee_identity\"/);
assert.match(kotlin,/takePersistableUriPermission/,'SAF access must be persisted');
assert.match(nav,/params\.get\('returnTo'\) === 'employees'/,'explicit employee return route must be honored');
assert.match(html,/generateEmployeeStatement/,'employee statement must have an explicit generation action');
assert.match(html,/getEmployeeAccountingStatement/,'employee statement must call the native posted-ledger bridge');
assert.doesNotMatch(html,/تم تأجيل الربط المحاسبي/,'completed employee ledger integration must replace the deferred placeholder');
assert.match(kotlin,/fun getEmployeeAccountingStatement\(employeeId: Long\)/,'employee ledger bridge must be exposed');
const statementBridges = [...kotlin.matchAll(/@JavascriptInterface\s+fun getEmployeeAccountingStatement\(employeeId: Long\): String\s*\{([\s\S]*?)\n\s*\}/g)];
assert.equal(statementBridges.length, 1, 'exactly one unambiguous employee statement bridge must be registered');
for (const [, body] of statementBridges) {
  assert.match(body,/requireBridgeSessionUserId\(\)/,'statement bridge must require an authenticated bridge session');
  assert.match(body,/checkPermission\("hr", "read"\)/,'statement bridge requires HR read permission');
  assert.match(body,/checkPermission\("accounting", "read"\)/,'statement bridge requires accounting read permission');
  assert.match(body,/requireCurrentStationId\(db, actorId\)/,'statement bridge must derive station scope from authenticated actor');
}
const statementBridge=kotlin.slice(kotlin.indexOf('fun getEmployeeAccountingStatement'),kotlin.indexOf('fun getEmployeeAccountingStatement')+1400);
assert.match(statementBridge,/checkPermission\("hr", "read"\)/,'employee statement requires HR read permission');
assert.match(statementBridge,/checkPermission\("accounting", "read"\)/,'employee statement requires accounting read permission');
assert.match(statementBridge,/requireCurrentStationId/,'employee statement must derive station scope from the authenticated session');
assert.match(kotlin,/db\.getEmployeePerformance\(employeeId, p\.optString\("review_month"\), stationId, canReadEmployees, canReadDrivers\)/,'performance reads are permission- and station-scoped');
assert.match(kotlin,/fun generateDriverReport\(jsonData: String = "\{\}"\)/,'driver report has a separate permission-gated bridge');
assert.match(kotlin,/db\.saveEmployeePerformance\(payload, actorId, stationId\)/,'performance writes must be station scoped');

assert.match(html,/generateDriverReport/,'reports query the station-scoped driver report endpoint');
assert.match(html,/employee-table-wrap/,'employee table receives a full-width mobile layout');

assert.ok(html.includes('body.ui-rehab .topbar .topbar-row > .header-actions'),'shared ui-rehab toolbar rules must not stretch or reverse header controls');
assert.ok(html.includes('width:max-content!important'),'header controls must occupy only their intrinsic width at physical left');
assert.ok(!html.includes('id="offline"'),'employees screen must not render a misleading Android Bridge/offline banner');
assert.ok(!html.includes("$('offline')"),'employees screen must not toggle the removed offline banner');
assert.ok(database.includes("upper(trim(privileged_role.role_code)) IN ('SUPER_ADMIN', 'ADMIN', 'STATION_MANAGER')"),'station manager role must retain system permission policy regardless of stored whitespace');
const actionBlock=html.match(/<div class="header-actions">([\s\S]*?)<\/div>/)?.[1]||'';
assert.ok(actionBlock.indexOf('onclick="goHome()"') < actionBlock.indexOf('id="themeBtn"'),'home and theme icons must retain their original order');
assert.match(html,/padding:8px!important;[\s\S]*?left:8px!important;[\s\S]*?top:8px!important;/,'header icon container must retain even padding at top and left');
