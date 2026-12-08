const fs = require('node:fs');
const assert = require('node:assert/strict');
const html = fs.readFileSync('app/src/main/assets/screens/employees.html', 'utf8');
const db = fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt', 'utf8');
const main = fs.readFileSync('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt', 'utf8');

for (const field of ['bank_name','bank_account','tax_deduction','other_deductions','extra_data']) assert.match(html, new RegExp(`\\['${field}'`));
assert.match(html, /\['national_id','text'/);
assert.match(html, /\['employee_code','text'.*1,1/s);
assert.doesNotMatch(html, /\['party_id'/);
assert.match(html, /type="date"/);
assert.match(html, /pattern="\[\+0-9 \(\)-\]\{7,\}"/);
assert.match(html, /data-screen="attendance\.html\?returnTo=employees"/);
assert.match(html, /data-screen="payroll\.html\?returnTo=employees"/);
assert.match(html, /data-screen="employee-payments\.html\?returnTo=employees" class="segment">الدفعات<\/button>/);
assert.doesNotMatch(html, /data-screen="training\.html"[^>]*>التدريب<\/button>/);
assert.match(html, /role="tablist"/);
assert.match(html, /role="tab"/);
assert.match(html, /aria-selected="false"/);
assert.match(html, /setAttribute\('aria-selected', 'true'\)/);
assert.match(html, /Segmented Control: shared visual state/);
assert.match(html, /ArrowLeft.*ArrowRight/s);
assert.match(html, /const departments = \{/);
assert.match(html, /function refreshEmployeeJobTitleOptions\(preserveValue = false, preferredValue = ''\)/);
assert.match(html, /job\.disabled = titles\.length === 0/);
assert.match(html, /refreshEmployeeJobTitleOptions\(\s*Boolean\(row\?\.job_title\),/s);
assert.match(html, /dep\.addEventListener/);
for (const [department, job] of [['المبيعات','كاشير'], ['الشؤون المالية','محاسب عام'], ['الصيانة والمرافق','فني صيانة مضخات']]) {
    assert.match(html, new RegExp(`'${department}':\\s*\\[[\\s\\S]*?'${job}'`));
}
assert.match(html, /function getEmployeeJobTitles\(department\)/);
assert.match(html, /const titles = getEmployeeJobTitles\(selectedDepartment\)/);
assert.match(html, /'أمين صندوق'/);
assert.match(html, /saveEmployeePerformance/);
assert.match(html, /status='terminated'/);
assert.match(html, /أرشفة هذا الموظف/);
assert.match(db, /CREATE TABLE IF NOT EXISTS employee_performance/);
assert.match(db, /CREATE TABLE IF NOT EXISTS employee_audit_log/);
assert.match(db, /migrateV32ToV33/);
assert.match(db, /fun saveEmployeePerformance/);
assert.match(db, /fun getEmployeePerformance/);
assert.doesNotMatch(db, /"employees" -> OperationalTableSpec\([\s\S]{0,500}?party_id/);
assert.match(main, /fun saveEmployeePerformance/);
assert.match(main, /fun getEmployeePerformance/);
console.log('Employee management contract PASS.');

// price-change-log screen contract: protects the custom DOM structure expected by its report logic.
const price = fs.readFileSync('app/src/main/assets/screens/price-change-log.html', 'utf8');
assert.match(price, /id=['"]reportTable['"]/);
assert.match(price, /exportRows/);
console.log('Price-change-log contract PASS.');
