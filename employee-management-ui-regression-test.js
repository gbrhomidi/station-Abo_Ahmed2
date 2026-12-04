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
assert.match(html,/employee-tree-group/,'tree mode must have grouped tree nodes');
assert.match(html,/left:10px!important/,'header actions must be pinned to physical left edge');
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
// nav was declared above; reuse the same source string.
assert.doesNotMatch(html,/<section class=\"performance-panel\"/,'performance panel must not remain below employee list');
assert.match(html,/getEmployeePerformance/,'saved evaluations must load from SQLite');
assert.match(html,/performanceRecords/,'evaluation rows must be stored in screen state');
assert.match(html,/performanceManagerModal/,'performance manager must use a modal');
assert.match(html,/performanceEmployeeSelect/,'new performance review must select a real employee');
assert.match(html,/performanceEmployeeSelect'\)\?\.value/,'empty employee selection must not dereference a missing selector');
assert.match(html,/filter\(row=>!row\.__driverRecord/,'driver-only rows must not receive employee performance reviews');
assert.match(html,/aria-label=\"رجوع\"/,'performance manager must have a top back button');
assert.match(html,/employee_performance/,'performance storage must be the dedicated SQLite table');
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
assert.match(html,/تم تأجيل الربط المحاسبي/,'employee ledger linkage must remain explicitly deferred');
