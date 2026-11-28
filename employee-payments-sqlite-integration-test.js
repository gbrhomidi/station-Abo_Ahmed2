const assert = require('node:assert/strict');
const fs = require('node:fs');
const { JSDOM } = require('jsdom');

const html = fs.readFileSync('app/src/main/assets/screens/employee-payments.html', 'utf8');
const source = {
  database: fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt', 'utf8'),
  activity: fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt', 'utf8')
};
const payments = [
  { id: 11, employee_id: 7, type: 'salary', amount: 1200, date: '2026-11-28 13:00:00', status: 'completed', operator: '5', operator_name: 'سامي المشغل', employee_name: 'أحمد الموظف', employee_name_ar: 'أحمد الموظف', description: 'راتب شهر نوفمبر' },
  { id: 12, employee_id: 7, type: 'advance', amount: 200, date: '2026-11-25 09:00:00', status: 'pending', operator: '5', operator_name: 'سامي المشغل', employee_name: 'أحمد الموظف', employee_name_ar: 'أحمد الموظف', description: 'سلفة' },
  { id: 13, employee_id: 7, type: 'deduction', amount: 50, date: '2026-10-31 10:00:00', status: 'pending', operator: '5', operator_name: 'سامي المشغل', employee_name: 'أحمد الموظف', employee_name_ar: 'أحمد الموظف', description: 'خصم' }
];
const calls = [];
let savedPayment;

function filterRows(params) {
  let rows = payments.slice();
  if (params.employee_id) rows = rows.filter(row => String(row.employee_id) === String(params.employee_id));
  if (params.type) rows = rows.filter(row => row.type === params.type);
  if (params.status === 'paid') rows = rows.filter(row => ['paid', 'completed'].includes(row.status));
  else if (params.status) rows = rows.filter(row => row.status === params.status);
  if (params.from_date) rows = rows.filter(row => row.date.slice(0, 10) >= params.from_date);
  if (params.to_date) rows = rows.filter(row => row.date.slice(0, 10) <= params.to_date);
  const offset = Number(params.offset || 0);
  const limit = Number(params.limit || 1000);
  return rows.slice(offset, offset + limit);
}

const bridge = {
  getEmployeePaymentRecords(json) {
    const params = JSON.parse(json);
    calls.push({ method: 'getEmployeePaymentRecords', params });
    return JSON.stringify({ success: true, data: filterRows(params) });
  },
  getEmployeePaymentReport(json) {
    const params = JSON.parse(json);
    calls.push({ method: 'getEmployeePaymentReport', params });
    return JSON.stringify({ success: true, data: filterRows(params) });
  },
  getEmployees() {
    calls.push({ method: 'getEmployees' });
    return JSON.stringify({ success: true, data: [{ id: 7, full_name: 'Ahmed', full_name_ar: 'أحمد الموظف', employee_code: 'EMP-007', status: 'active' }] });
  },
  getEmployeePaymentOperators() {
    calls.push({ method: 'getEmployeePaymentOperators' });
    return JSON.stringify({ success: true, data: [{ id: 5, username: 'sami', full_name: 'Sami', full_name_ar: 'سامي المشغل', status: 'active' }] });
  },
  getActiveCashBoxes() {
    calls.push({ method: 'getActiveCashBoxes' });
    return JSON.stringify({ success: true, data: [{ id: 21, box_name_ar: 'الصندوق الرئيسي', current_balance: 5000, status: 'active' }] });
  },
  getBankAccounts() {
    calls.push({ method: 'getBankAccounts' });
    return JSON.stringify({ success: true, data: [{ id: 31, account_name_ar: 'حساب البنك', status: 'active' }] });
  },
  saveEmployeePaymentRecord(json) {
    savedPayment = JSON.parse(json);
    calls.push({ method: 'saveEmployeePaymentRecord', params: savedPayment });
    return JSON.stringify({ success: true, data: 14 });
  }
};

const pause = () => new Promise(resolve => setTimeout(resolve, 0));

async function run() {
  assert.match(html, /id="themeIcon"[\s\S]*?fas fa-moon/);
  assert.match(html, /fas fa-sun/);
  assert.match(html, /id="homeBtn"[\s\S]*?fas fa-house/);
  assert.match(html, /:root:not\(\[data-theme="dark"\]\) \.kpi[\s\S]*?#071b49/);
  assert.match(html, /window\.openEmployeePicker\s*=\s*openEmployeePicker/);
  assert.match(html, /fetchPaymentRows\(filters, 'getEmployeePaymentReport'\)/);
  assert.match(html, /state\.summaryReportRows\s*=\s*await runDatabaseReport/);
  assert.match(source.activity, /@JavascriptInterface\s+fun getEmployeePaymentOperators\(\)/);
  assert.match(source.database, /fun getEmployeePaymentOperators\(stationScopeId: Int\)/);
  assert.match(source.database, /date\(ep\.date\) >= date\(\?\)/);
  assert.match(source.database, /date\(ep\.date\) <= date\(\?\)/);
  assert.match(source.database, /ORDER BY date\(ep\.date\) DESC, ep\.id DESC LIMIT \? OFFSET \?/);
  assert.match(source.database, /LOWER\(ep\.status\) IN \('paid', 'completed'\)/);

  const dom = new JSDOM(html, {
    runScripts: 'dangerously',
    url: 'https://app.test/employee-payments.html',
    beforeParse(window) {
      window.AndroidInterface = bridge;
      window.businessDayDate = () => '2026-11-28';
      window.confirm = () => true;
    }
  });
  const { window } = dom;
  await pause();
  await pause();

  assert.equal(window.document.querySelectorAll('#cards .card').length, 3, 'main screen loads records from SQLite bridge');
  assert.equal(window.document.getElementById('kPaid').textContent.replace(/[١]/g, '1'), '1', 'completed database records count as paid');
  assert.match(window.document.getElementById('cards').textContent, /سامي المشغل/);
  assert.ok(calls.some(call => call.method === 'getEmployeePaymentRecords'));

  window.document.getElementById('newBtn').click();
  await pause();
  assert.equal(window.document.querySelector('#employee_id option[value="7"]')?.textContent, 'أحمد الموظف');
  assert.equal(window.document.querySelector('#operator option[value="5"]')?.textContent, 'سامي المشغل');
  assert.equal(window.document.querySelector('#cash_box_id option[value="21"]')?.textContent.includes('الصندوق الرئيسي'), true);
  assert.equal(window.document.querySelector('#bank_account_id option[value="31"]')?.textContent, 'حساب البنك');
  window.openEmployeePicker();
  await pause();
  window.document.querySelector('#employeePickerOverlay [data-emp-id="7"]').click();
  assert.equal(window.document.getElementById('employee_id').value, '7');
  window.document.getElementById('operator').value = '5';
  window.document.getElementById('amount').value = '1500';
  window.document.getElementById('saveBtn').click();
  await pause();
  await pause();
  assert.equal(savedPayment.employee_id, 7);
  assert.equal(savedPayment.type, 'salary', 'form maps payment type to employee_payments.type');
  assert.equal(savedPayment.date, '2026-11-28', 'form maps payment date to employee_payments.date');
  assert.equal(savedPayment.operator, '5');
  assert.equal(savedPayment.status, 'pending');
  assert.equal(savedPayment.cash_box_id, 0, 'an unpaid payment carries no cash source or cash movement');
  assert.equal(savedPayment.bank_account_id, 0);

  window.document.getElementById('newBtn').click();
  await pause();
  window.document.getElementById('employee_id').value = '7';
  window.document.getElementById('payment_type').value = 'bonus';
  window.document.getElementById('amount').value = '25';
  window.document.getElementById('status').value = 'paid';
  window.document.getElementById('status').dispatchEvent(new window.Event('change'));
  window.document.getElementById('cash_box_id').value = '21';
  window.document.getElementById('payment_reference').value = 'BONUS-2026-01';
  window.document.getElementById('saveBtn').click();
  await pause();
  await pause();
  assert.equal(savedPayment.status, 'paid');
  assert.equal(savedPayment.type, 'bonus');
  assert.equal(savedPayment.cash_box_id, 21, 'paid payment carries its selected station cash source');
  assert.equal(savedPayment.bank_account_id, 0);
  assert.equal(savedPayment.reference, 'BONUS-2026-01');

  window.document.getElementById('reportBtn').click();
  window.document.getElementById('runSummaryReport').click();
  await pause();
  await pause();
  let report = calls.filter(call => call.method === 'getEmployeePaymentReport').at(-1);
  assert.equal(report.params.from_date, '2026-11-28');
  assert.equal(report.params.to_date, '2026-11-28');
  assert.match(window.document.getElementById('summaryResult').textContent, /أحمد الموظف/);
  assert.match(window.document.getElementById('summaryResult').textContent, /راتب/);
  assert.match(window.document.getElementById('summaryResult').textContent, /مدفوعة/);

  window.document.querySelector('#reportTabs [data-report="salary"]').click();
  window.document.getElementById('salaryMonth').value = '2026-11';
  window.document.getElementById('runSalaryReport').click();
  await pause();
  report = calls.filter(call => call.method === 'getEmployeePaymentReport').at(-1);
  assert.equal(report.params.type, 'salary');
  assert.equal(report.params.from_date, '2026-11-01');
  assert.equal(report.params.to_date, '2026-11-30');

  window.document.querySelector('#reportTabs [data-report="advance"]').click();
  window.document.getElementById('advanceStatus').value = 'paid';
  window.document.getElementById('runAdvanceReport').click();
  await pause();
  report = calls.filter(call => call.method === 'getEmployeePaymentReport').at(-1);
  assert.equal(report.params.type, 'advance');
  assert.equal(report.params.status, 'paid');

  window.document.querySelector('#reportTabs [data-report="deduction"]').click();
  window.document.getElementById('deductionFrom').value = '2026-10-01';
  window.document.getElementById('deductionTo').value = '2026-10-31';
  window.document.getElementById('runDeductionReport').click();
  await pause();
  report = calls.filter(call => call.method === 'getEmployeePaymentReport').at(-1);
  assert.equal(report.params.type, 'deduction');
  assert.equal(report.params.from_date, '2026-10-01');
  assert.equal(report.params.to_date, '2026-10-31');

  window.close();
  console.log('Employee payments SQLite bridge, forms, scoped choices, filtered reports, and theme regression PASS.');
}

run().catch(error => {
  console.error(error);
  process.exitCode = 1;
});
