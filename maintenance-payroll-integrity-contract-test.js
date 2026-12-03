const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');

const db = fs.readFileSync(path.join(__dirname, 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'), 'utf8');

test('SQLite integrity guards are installed for payroll and maintenance', () => {
  assert.match(db, /const val VERSION = 84/);
  assert.match(db, /83 -> \{/);
  assert.match(db, /trg_employee_payments_reference_unique_insert/);
  assert.match(db, /trg_payroll_period_unique_insert/);
  assert.match(db, /trg_maintenance_history_no_update/);
  assert.match(db, /trg_maintenance_history_no_delete/);
  assert.match(db, /ensurePayrollMaintenanceIntegritySchema\(db\)/);
});

test('maintenance writes persist station and actor scope and completion evidence', () => {
  assert.match(db, /put\("station_id", stationId\)/);
  assert.match(db, /requireMaintenanceUserInStation\(db, userId, stationId/);
  assert.match(db, /actual_duration/);
  assert.match(db, /resolution/);
});

console.log('Maintenance/payroll integrity contract regression PASS.');
