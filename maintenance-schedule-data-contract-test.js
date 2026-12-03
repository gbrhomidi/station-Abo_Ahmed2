'use strict';
const fs = require('fs');
const html = fs.readFileSync('app/src/main/assets/screens/maintenance-schedule.html', 'utf8');
const db = fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt', 'utf8');
const checks = [
  ['bounded server page size', /const LIST_PAGE_SIZE = 100/.test(html)],
  ['SQLite report used for list retrieval', /invoke\('generate'\+suffix\+'Report',\[JSON\.stringify\(payload\)\]\)/.test(html)],
  ['offset-based page navigation', /offset:\(state\.page-1\)\*LIST_PAGE_SIZE/.test(html)],
  ['search sent to SQLite', /search:\$\('searchInput'\)\.value\|\|''/.test(html)],
  ['pagination consumes total_count and total_pages', /total_count/.test(html) && /total_pages/.test(html)],
  ['page controls rendered and invoke reload', /function renderSchedulePagination/.test(html) && /state\.page=next;reloadData\(\)/.test(html)],
  ['report query is bounded and offset-based', /limit:LIST_PAGE_SIZE,offset:\(reportPage-1\)\*LIST_PAGE_SIZE/.test(html)],
  ['report modal supports SQLite pagination', /async function generateReport\(requestedPage\)/.test(html) && /offset:\(reportPage-1\)\*LIST_PAGE_SIZE/.test(html) && /data-report-page/.test(html)],
  ['inline report button function is exposed globally', /Object\.assign\(window, \{goHome, openReport, generateReport,/.test(html)],
  ['export fetches bounded batches', /const EXPORT_BATCH_SIZE = 5000/.test(html) && /for\(let offset=rows\.length;offset<total;offset\+=EXPORT_BATCH_SIZE\)/.test(html)],
  ['export validates complete result count', /if\(rows\.length!==total\)/.test(html)],
  ['export has explicit safety cap', /const MAX_EXPORT_ROWS = 100000/.test(html)],
  ['CSV fields are escaped and rows use CRLF', /text\.replace\(\/"\/g,'""'\)/.test(html) && /join\('\\r\\n'\)/.test(html)],
  ['existing CRUD bridge config retained', /"listMethod":"getMaintenanceScheduleRecords"/.test(html) && /"reportKind":"operational:MaintenanceSchedule"/.test(html)],
  ['native schedule enrichment exposes due fields', /enrichMaintenanceScheduleRows\(db, result\)/.test(db) && /next_due_date/.test(db) && /days_until_due/.test(db) && /meter_due/.test(db) && /is_due/.test(db)],
  ['native engine supports meter and weekly day rules', /frequency == "meter_based"/.test(db) && /TemporalAdjusters\.nextOrSame/.test(db) && /dayNames/.test(db)],
  ['schedule UI consumes native due fields without local date arithmetic', /row\.next_due_date/.test(html) && /row\.days_until_due/.test(html) && !/function nextDueDate\(row\) \{[\s\S]*plusWeeks/.test(html)]
];
for(const [name,ok] of checks)console.log((ok?'PASS ':'FAIL ')+name);
if(checks.some(x=>!x[1]))process.exit(1);
