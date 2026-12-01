from html.parser import HTMLParser
from pathlib import Path
import re
import subprocess
import sys

ROOT = Path(__file__).parent / 'app/src/main/assets/screens'
CASES = {
    'messages.html': ['messageList', 'statsDashboard', 'searchInput', 'getSmsMessagesPage', 'getSmsOperationalHealth', 'getSmsConversationTrace', 'getSmsWeeklyAnalytics'],
    'message-log.html': ['contentArea', 'statsContainer', 'tabsContainer', 'getSmsLogs'],
    'debt-reminders.html': ['cardsContainer', 'paymentModal', 'reminderModal', 'getCustomerDebts', 'addNotification', 'makePayment'],
    'whitelist.html': ['cardsContainer', 'whitelistForm', 'getWhitelist', 'addWhitelist', 'updateWhitelist', 'removeWhitelist'],
    'SmsCoreDiagnostics.html': ['smsList', 'rawData', 'getDatabaseInfo', 'getTableCounts', 'getRecentActivity'],
    'notification-templates.html': ['cardsContainer', 'templateForm', 'getNotificationTemplates', 'updateNotificationTemplate', 'deleteNotificationTemplate'],
    'notification-inbox.html': ['cardsContainer', 'getNotifications', 'markNotificationRead'],
    'users.html': ['getStations', 'getEmployees', 'searchUsers', 'addUser', 'updateUser', 'getLastSelectedFileUri', 'getImageDataUrl'],
    'shifts.html': ['getShiftFormContext', 'saveShiftRecordTyped', 'getOpenShiftForManagement', 'closeOpenShiftForManagement', 'closeOpenShiftBtn'],
    'orders.html': ['getProducts', 'getSalesTransactionRecords', 'getOpenShiftForManagement', 'saveSalesTransactionRecord', 'updateSalesTransactionRecord', 'generateSalesTransactionReport'],
    'deliveries.html': ['getDeliverySaleContext', 'getLatestCustomerSaleForDelivery', 'saveDeliveryRecord', 'updateDeliveryRecord', 'generateDeliveryManagementReport', 'getDeliveryReportOptions'],
    'receipts.html': ['getReceiptRecords', 'saveReceiptRecord', 'cash_amount', 'cheque_amount', 'bank_amount', 'counter_account_id', 'getFinancialPostingAccounts', 'idempotency_key', 'pendingCreateKey'],
    'cash-movements.html': ['getCashMovementRecords', 'saveCashMovementRecord', 'counter_account_id', 'getFinancialPostingAccounts', 'idempotency_key', 'pendingCreateKey'],
    'expenses.html': ['getExpenseRecords', 'saveExpenseRecord', 'approveExpenseRecord', 'input_vat_account_id', 'syncExpenseTotal', 'idempotency_key', 'pendingCreateKey'],
    'stock-levels.html': ['getStockLevelsPage', 'loadPage', 'filterInventory', 'advancedFilter', 'searchStock'],
    'inventory-movements.html': ['getInventoryMovementPage', 'getInventoryMovementUnifiedStats', 'addStockMovement', 'archiveStockMovement'],
    'inventory-alerts.html': ['getStockAlertRecords', 'resolveStockAlertRecord', 'inventory-movements.html?product_id='],
    'fiscal-periods.html': ['getFiscalPeriods', 'closeFiscalPeriod', 'reopenFiscalPeriod'],
    'financial-integrity.html': ['runFinancialIntegrityAudit', 'runHistoricalFinancialReconciliation', 'repairHistoricalFinancialData'],
    'bank-reconciliation.html': ['runFinancialIntegrityAudit', 'bank_account_reconciliation', 'expected_balance_from_ledger'],
    'reports-reconciliation.html': ['runHistoricalFinancialReconciliation', 'runFinancialIntegrityAudit'],
    'cash-deposits.html': ['getCashDepositRecords', 'saveCashDepositRecord', 'تنبيه محاسبي'],
    'maintenance-requests.html': ['saveMaintenanceRequestRecord', 'getMaintenanceRequestRecords', 'configureMaintenanceRequestForm', 'getMaintenanceRequestContext', 'openMaintenancePhotoPicker', 'maintenance_before', 'maintenance_after', 'getFixedAssetRecords', 'getUsers', 'generateMaintenanceRequestReport', 'chooseExportFolder', 'printMaintenanceReport'],
    'maintenance-schedule.html': ['saveMaintenanceScheduleRecord', 'getMaintenanceScheduleRecords', 'configureMaintenanceScheduleForm'],
    'tanks.html': ['getTankRecords', 'saveTankRecord', 'updateTankRecord', 'operational:Tank', 'populateFormSelects'],
    'pumps.html': ['getPumpRecords', 'savePumpRecord', 'updatePumpRecord', 'refreshDynamicSelects'],
    'meter-readings.html': ['getMeterReadingRecords', 'saveMeterReadingRecord', 'operational:MeterReading', 'getPumpNozzleRecords', 'populateFormSelects'],
    'tank-filling.html': ['getTankLevelRecords', 'saveTankLevelRecord', 'operational:TankLevel', 'getTankRecords', 'populateFormSelects'],
    'quality-checks.html': ['getFuelQualityRecords', 'saveFuelQualityRecord', 'operational:FuelQuality', 'getTankRefillRecords', 'populateFormSelects'],
    'equipment-calibration.html': ['getCalibrationRecords', 'saveCalibrationRecord', 'operational:Calibration', 'getPumpNozzleRecords', 'loadEntityOptions']
}

class DOMAudit(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = []
    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        if attrs.get('id'):
            self.ids.append(attrs['id'])

failed = 0
for name, required in CASES.items():
    path = ROOT / name
    if not path.exists():
        print(f'FAIL {name}: file missing'); failed += 1; continue
    html = path.read_text(encoding='utf-8', errors='replace')
    parser = DOMAudit(); parser.feed(html)
    checks = [
        (bool(re.search(r'<html[^>]*\bdir=["\']rtl["\']', html, re.I)), 'RTL'),
        ('theme.css' in html or name == 'inventory-alerts.html', 'shared or self-contained theme CSS'),
        (not re.search(r'!party\s*&&\s*party\.', html), 'null-safe party access'),
        (len(parser.ids) == len(set(parser.ids)), 'unique DOM ids'),
    ] + [(token in html, token) for token in required]
    if name == 'maintenance-requests.html':
        checks += [
            ('window.onStationFileSelected' in html and 'maintenancePhotoState' in html, 'native photo picker callback persists selected references'),
            ('length>=4' in html and 'الحد الأقصى 4 صور لكل مرحلة' in html, 'four-photo limit enforced independently for before/after'),
            ('getStationFilePreviewDataUrl' in html, 'persisted content URI previews restored through native bridge'),
            ('getMaintenanceRequestContext' in html and 'station_id' in html and 'context.user_id' in html, 'station and reporter ID sourced from authenticated session'),
            ('getFixedAssetRecords' in html and 'getUsers' in html and "promoteSelect('assigned_to')" in html and "promoteSelect('approved_by')" in html and 'maintenanceContext.station_id' in html, 'asset, assignee and approver references use station-scoped SQLite IDs'),
            ("invoke('getFixedAssetRecords',[JSON.stringify({limit:200,offset:0,search:'',include_archived:false})])" in html, 'asset dropdown uses the fixed-assets screen page contract'),
            ('loadMaintenanceReferences(row);' in html and 'loadMaintenanceReferenceData' not in html and 'getAssets' not in html, 'one non-racing native asset lookup populates the request form'),
            ('from_date:from,to_date:to' in html and 'generateMaintenanceRequestReport' in html, 'date-bounded operational report generated through SQLite'),
            ('maintenanceReportType' in html and 'costs' in html and 'overdue' in html and 'asset' in html, 'advanced maintenance report categories present'),
            ('chooseExportFolder' in html and 'onExportFolderResult' in html, 'CSV export uses Android SAF callback rather than browser download'),
            ('printCurrentPageWithTitle' in html, 'native print/PDF title contract'),
            ('businessDayDate()' in html, 'overdue calculation uses business-day helper'),
            (html.count("invoke('getMaintenanceRequestContext'") == 1, 'authenticated session context is fetched exactly once per form'),
            ('renderMaintenanceReport' in html and "type==='asset'" in html and 'إجمالي تكلفة الصيانة' in html, 'asset report groups repeated failures and cost report aggregates actual costs'),
            ('appendMaintenanceRequestFilters' in Path('app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt').read_text(encoding='utf-8'), 'maintenance status and operational filters are enforced by native SQLite'),
            ('query.priority=\'urgent\'' in html and 'query.scheduled_before=businessDayDate()' in html and 'query.assigned_to=0' in html and 'query.approved_by=0' in html and 'query.scheduled_only=true' in html, 'maintenance top tabs send SQL-backed urgency, overdue, assignment, approval and schedule filters'),
            ('has_costs:true' in html and 'scheduled_only:true' in html and 'approved_by:0' in html and 'assigned_to:0' in html, 'bottom report actions request filtered SQLite datasets rather than only filtering loaded cards'),
            ('maintenanceActionTitle' in html and 'maintenanceActionBody' in html and 'data-maint-action-edit' in html, 'bottom navigation renders dedicated operational action workspaces'),
            ('maintenanceSideToggle.addEventListener' in html and html.count('maintenanceSideToggle.addEventListener') == 1, 'sidebar toggle is bound once in the maintenance extension'),
            ('queryMaintenanceTab' in html and "invoke('getMaintenanceRequestRecords',[JSON.stringify(query)])" in html and 'query.status=state.filter' in html, 'top maintenance tabs execute fresh SQLite list queries with filter predicates'),
            ('openMaintenanceBottomAction' in html and "invoke('getMaintenanceRequestRecords'" in html and 'maintenanceActionModal' in html and 'openMaintenanceBottomReport' not in html, 'bottom navigation opens dedicated SQLite-backed workspaces, not the advanced report modal'),
            ("if(state.filter==='urgent')query.priority='urgent'" in html, 'urgent refresh includes both high and critical priorities'),
            ('.bottom-nav .nav-item{font-size:.84rem!important' in html and '.filter-chip{font-size:.84rem!important' in html, 'bottom navigation typography matches top filter typography'),
            ('data-key="before_photos"' in html and 'data-key="after_photos"' in html and 'grid-template-columns:repeat(4,minmax(0,1fr))' in html, 'before and after photo previews use full-width four-column rows'),
            ("if(state.filter==='urgent')query.priority='urgent'" in html, 'urgent refresh includes both high and critical priorities'),
            ('.bottom-nav .nav-item{font-size:.84rem!important' in html and '.filter-chip{font-size:.84rem!important' in html, 'bottom navigation typography matches top filter typography'),
            ('.form-group:has([data-key="before_photos"])' in html and '.form-group:has([data-key="after_photos"])' in html and 'grid-template-columns:repeat(4,minmax(0,1fr))' in html, 'before and after photo previews use full-width four-column rows'),
            ('maintenanceStatModal' in html and 'renderMaintenanceStatModal' in html and "openModal(null,'maintenanceStatModal')" in html, 'maintenance KPI cards open data-linked detail modal'),
            ('maintenance-section-title' in html and 'سجل الصيانة' in html and 'maintenanceViewToggle' in html and 'data-view-mode="tree"' in html, 'record header and three view controls share a responsive row'),
            ('data-action="add"' in html and html.index('data-action="refresh"') < html.index('data-action="add"'), 'new request is directly below sidebar refresh'),
            ('maintenance-cashboxes-parity' in html and '.sidebar-btn' in html and '.stats-grid .stat-card' in html, 'sidebar and KPI visual system follows cashboxes'),
            ('sidebarOverlay' in html and 'maintenanceCloseSidebar' in html, 'sidebar overlay and dismissal are wired'),
            ('.bottom-nav .nav-item{font-size:.84rem!important;font-weight:800!important}' in html and '.filter-chip{font-size:.84rem!important;font-weight:800!important}' in html, 'top and bottom tab typography is identically sized and bold'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no mock maintenance records'),
        ]
    if name == 'users.html':
        checks += [
            ('<input id="roleId" type="hidden"' in html, 'hidden role field'),
            ('<select id="roleId"' not in html, 'no role dropdown'),
            ('syncEmployeeDerivedFields' in html, 'employee job_title derivation'),
            ('preferred_language:$(\'preferredLanguage\').value' in html, 'preferred language persistence'),
            ('branch_id' in html and 'company_id' in html, 'station branch/company mapping'),
            ('avatar_path:$(\'avatarPath\').value' in html, 'avatar_path persistence'),
            ('getImageDataUrl' in html, 'avatar re-read/display bridge'),
            ('must_change_password:(state.editingId===0?1:' in html, 'password-change flag persistence'),
            (not any(x in html for x in ('Math.random(', 'TODO', 'Mock Data', 'Fake Data')), 'no fake/mock user data'),
        ]
    if name == 'shifts.html':
        checks += [
            ('option.value = person.id ?? person.employee_id ?? "";' in html, 'cashier employee id'),
            ('لا يملك حساب مستخدم مرتبطاً' not in html, 'no employee-user cashier validation'),
            ('closeOpenShiftBtn' in html and 'openShiftOverlay' in html, 'open-shift close modal'),
            ('getOpenShiftForManagement' in html and 'closeOpenShiftForManagement' in html, 'SQLite open/close bridge contract'),
            ('SQLite' in html or 'sqlite' in html.lower(), 'SQLite-backed shift messaging'),
            (not any(x in html for x in ('Math.random(', 'TODO', 'Mock Data', 'Fake Data')), 'no fake/mock shift data'),
        ]

    if name == 'orders.html':
        checks += [
            ('getSalesTransactionFormContext' not in html, 'no stale form-context bridge contract'),
            ('getOpenShiftForManagement' in html and 'ensureOpenShift' in html, 'native open-shift gate'),
            ('getProducts' in html and 'getSalesTransactionRecords' in html, 'real product/order bridge contracts'),
            ('payment_method' in html and 'item_kind' in html, 'server-side tab query parameters'),
            ('appearance:none' in html and 'background-image:url' in html, 'single custom dropdown arrow'),
            ('hidden: true' in html and 'invoice_number' in html and 'receipt_number' in html, 'internal fields hidden from UI'),
            ('defaultValue: 1000' in html and 'ادخل رسوم الخدمة' in html, 'service fee default and hint'),
            ('getProductPriceHistory' in html, 'effective product price lookup'),
            ("setCalcValue('subtotal', subtotal)" not in html, 'subtotal calculation uses defined base value'),
            ("x.vehicle_id" in html and "vehicle.driver_id" in html, 'vehicle-driver relationship uses real FK data'),
            ("brand" in html and "model" in html and "plate_number" in html, 'vehicle display includes brand/model and plate'),
            ('window.print' in html and '@media print' in html, 'report print uses rendered report'),
            ('new Date().toISOString().slice(0, 10)' not in html, 'local-date boundary'),
            ("var readonlyAttr = def.auto ? 'readonly disabled' : (def.readonly ? 'disabled' : '');" in html, 'disabled state is field-definition driven'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no fake/mock order data'),
        ]

    if name == 'stock-levels.html':
        checks += [
            ('async async function' not in html, 'no malformed double-async declarations'),
            ('async function loadLowStockProducts()' in html, 'low-stock loader is await-safe'),
            ('async function applyFilters()' in html, 'filter handler is await-safe'),
            ('async function performSearch()' in html, 'search handler is await-safe'),
            ('async function saveNewProduct()' in html, 'save handler is await-safe'),
            ('AndroidInterface.getStockLevelsPage' in html, 'single station-scoped SQLite page bridge'),
            ('applyPageData(data)' in html and 'data.stats' in html, 'statistics are bound from backend response'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no fake/mock stock data'),
        ]

    if name == 'reports-reconciliation.html':
        checks += [
            ('getReportExceptions' not in html, 'no stale/unavailable reconciliation bridge method'),
            ('runHistoricalFinancialReconciliation' in html and 'runFinancialIntegrityAudit' in html, 'actual financial audit bridge contracts'),
        ]
    if name == 'maintenance-requests.html':
        checks += [
            ("choose('asset_type',[['tank','خزان'],['pump','مضخة'],['nozzle','فوهة'],['generator','مولد'],['building','مبنى'],['other','أصل آخر']],'other')" in html, 'maintenance request asset type values match fixed_assets'),
            ("if(code){code.required=false;code.readOnly=true;" in html and "if(!state.editing)delete payload.request_code;" in html, 'request code is generated internally and not required from the user'),
            ("station_id:'المحطة'" in html and "before_photos:'صور ما قبل الصيانة'" in html and "after_photos:'صور ما بعد الصيانة'" in html, 'maintenance request field labels are Arabic'),
        ]
    if name == 'maintenance-schedule.html':
        checks += [
            (html.index('data-action="refresh"') < html.index('data-action="add"'), 'add schedule follows refresh in sidebar'),
            ('{ id: \'add\'' not in html and 'case \'add\': openForm(null); break;' in html, 'add schedule is only exposed from the sidebar'),
            ('"key": "meter_trigger"' in html and html.index('"key": "meter_trigger"') < html.index('"key": "is_active"'), 'active field follows meter limit in the form definition'),
            ("assetType.innerHTML='<option value=\"tank\">خزان</option><option value=\"pump\">مضخة</option>" in html, 'schedule asset type values include pump and tank'),
            ("if(code){code.required=false;code.readOnly=true;" in html and "if(!state.editing)delete payload.schedule_code;" in html, 'schedule code is generated internally and not required from the user'),
            ("frequency.innerHTML='<option value=\"daily\">يومي</option>" in html, 'schedule frequency values remain constrained to supported values'),
        ]
    if name in {'quality-checks.html', 'equipment-calibration.html', 'tank-filling.html', 'meter-readings.html'}:
        cfg_start = html.find('"fields": [', html.find('const CFG'))
        cfg_end = html.find('],', cfg_start)
        cfg_fields = html[cfg_start:cfg_end] if cfg_start >= 0 and cfg_end > cfg_start else ''
        field_labels = re.findall(r'"label"\s*:\s*"([^"]+)"', cfg_fields)
        field_types = re.findall(r'"type"\s*:\s*"([^"]+)"', cfg_fields)
        checks += [
            (bool(cfg_fields) and bool(field_labels), 'operational form has explicit field definitions and labels'),
            (bool(field_labels) and all(re.search(r'[\u0600-\u06FF]', label) for label in field_labels), 'all configured form labels are Arabic'),
            (bool(field_types) and all(kind in {'text', 'number', 'date', 'select', 'textarea'} for kind in field_types), 'configured form controls use supported input types'),
            ('id="operational-stat-card-alignment"' in html, 'statistical cards and their values are centered'),
        ]
    if name == 'pumps.html':
        checks += [
            ("async function generateReport()" in html and "invoke('generatePumpReport', [JSON.stringify(payload)])" in html, 'pump reports are queried from the SQLite report bridge'),
            ('state.reportRows = list' in html and 'state.reportGenerated ? (state.reportRows || []) : state.filtered' in html, 'pump report export and print use the exact generated report result'),
            ("invoke(m, m === CFG.listMethod ? [JSON.stringify({ limit: 500, search: $('searchInput').value || '' })] : [])" in html, 'pump operational list bridge receives its JSON payload'),
            ('await refreshDynamicSelects(form, row)' in html, 'pump form resolves station/tank/employee foreign keys'),
            ('async function loadLookups()' in html or 'loadLookupData()' in html, 'pump reference data has a dedicated loader'),
        ]
    if name == 'meter-readings.html':
        checks += [
            ("invoke('getPumpNozzleRecords', [JSON.stringify({})])" in html, 'nozzle lookup calls the JSON-argument bridge correctly'),
            ("invoke('getStations', [])" in html and "invoke('getPumps', [])" in html and "invoke('getShifts', [])" in html, 'station, pump and shift lookups use zero-argument bridges'),
        ]
    if name == 'equipment-calibration.html':
        checks += [
            ("['completed', 'مكتملة']" in html and "['scheduled', 'مجدولة']" in html, 'calibration completed/scheduled status choices'),
            ("['in_progress', 'قيد التنفيذ']" in html and "['failed', 'فاشلة']" in html, 'calibration in-progress/failed status choices'),
            ("'قيد التنفيذ': 'in_progress'" in html and "'فاشلة': 'failed'" in html, 'calibration status label normalization'),
            ("if (def.key === 'entity_id')" in html and "data-needs-options=\"true\"" in html, 'calibration entity selector is SQLite-backed'),
            ("loadEntityOptions(currentType, row.entity_id)" in html, 'calibration edit restores selected SQLite entity'),
        ]
        checks += [
            ("invoke('getPumpNozzleRecords', [JSON.stringify({})])" in html, 'calibration nozzle lookup calls the JSON-argument bridge correctly'),
            ('loadEntityOptions(entityType' in html, 'calibration entity selector loads station-scoped equipment'),
        ]
    if name in {'tanks.html', 'tank-filling.html', 'quality-checks.html'}:
        checks += [
            ('async function populateFormSelects(row)' in html, 'foreign-key selectors are populated from SQLite before form display'),
            ('data-needs-options="true"' in html, 'database-backed foreign-key fields are rendered as selectors'),
        ]
    if name == 'cash-deposits.html':
        checks += [
            ('"updateMethod": ""' in html, 'posted cash deposits cannot be edited'),
            ('"deleteMethod": "reverseCashDepositRecord"' in html, 'deposit cancellation is a compensating reversal'),
            ('"deleteCashDepositRecord"' not in html, 'no generic cash-deposit deletion route'),
            ('سيتم عكس القيد والإيداع' in html and 'خصمه من البنك' in html, 'reversal warns that cash and bank balances will change'),
        ]
    if name == 'receipts.html':
        checks += [
            ('cash_amount' in html and 'cheque_amount' in html and 'bank_amount' in html and 'other_amount' in html, 'receipt validates its tender breakdown'),
            ('counter_account_id' in html and 'getFinancialPostingAccounts' in html, 'non-customer receipt requires an explicit posting account'),
            ('"deleteMethod": "deleteReceiptRecord"' in html, 'receipt cancellation routes to financial reversal'),
        ]
    if name == 'cash-movements.html':
        checks += [
            ('"counter_account_id": { method: "getFinancialPostingAccounts"' in html, 'movement requires an actual general-ledger counter-account'),
            ('"deleteMethod": "deleteCashMovementRecord"' in html, 'movement cancellation routes to linked journal reversal'),
            ('{ value: "deposit",' not in html and '{ value: "transfer",' not in html, 'no unsupported movements bypass deposit/transfer documents'),
        ]
    if name == 'expenses.html':
        checks += [
            ('"approveMethod": "approveExpenseRecord"' in html and 'data-table-approve' in html, 'pending expenses use an explicit approval and posting route'),
            ('"input_vat_account_id": { method: "getFinancialPostingAccounts"' in html, 'recoverable VAT must select a GL account'),
            ('readonly aria-readonly="true"' in html and 'syncExpenseTotal' in html, 'expense total is computed, not user-entered'),
        ]
    if name == 'fiscal-periods.html':
        checks += [
            ("confirm(" in html and "reason.trim().length<5" in html, 'period close/reopen requires confirmation and a meaningful reason'),
            ('fail closed' in html.lower() or 'لم يتم افتراض أن الأشهر مفتوحة' in html, 'unrecognized fiscal-period response does not guess month status'),
        ]
    if name == 'financial-integrity.html':
        checks += [
            ("typed.trim()!=='إصلاح'" in html, 'historical repair requires typed confirmation'),
            ('runFinancialIntegrityAudit' in html and 'runHistoricalFinancialReconciliation' in html, 'audit and historical reconciliation use existing bridge contracts'),
        ]
    if name == 'bank-reconciliation.html':
        checks += [
            ('لا يستورد كشف حساب مصرفياً خارجياً' in html, 'internal ledger reconciliation scope disclosed'),
            ('runFinancialIntegrityAudit' in html, 'bank reconciliation uses existing read-only audit'),
        ]

    if name == 'inventory-movements.html':
        checks += [
            ('async async function' not in html, 'no malformed double-async declarations'),
            ('async function loadStats()' in html, 'statistics loader is await-safe'),
            ('getInventoryMovementPage' in html and 'getInventoryMovementUnifiedStats' in html, 'real movement/statistics bridge contracts'),
            ('addStockMovement' in html and 'archiveStockMovement' in html, 'real movement write/archive contracts'),
            ('activeMovementFilters' in html and 'currentPage' in html, 'filters and pagination are state-backed'),
            ('function escapeHtml(' in html, 'HTML escaping helper is defined before use'),
            ('await loadProducts()' in html and 'await loadFuelTypes()' in html, 'product/fuel pickers refresh from SQLite on open'),
            ('inventory_value' in html and 'inbound_quantity' in html and 'outbound_quantity' in html, 'analytics cards bind semantic SQLite metrics'),
            ('grid-template-columns:repeat(2,minmax(0,1fr)) !important' in html, 'stats and field grids are forced to two columns on small and large phones'),
            ('field-click-picker' in html and 'onclick="openProductPicker(\'filter\')"' in html and 'onclick="openFuelPicker(\'filter\')"' in html, 'filter product/fuel fields open the SQLite picker directly without outer selection buttons'),
            ('onclick="openProductPicker(\'analytics\')"' in html and 'onclick="openFuelPicker(\'analytics\')"' in html, 'analytics product/fuel fields open the SQLite picker directly'),
            ('onclick="openFuelPicker(\'create\')"' in html and 'id="movement-quantity"' in html and 'id="fuel-movement-fields"' in html, 'fuel movement has direct fuel picker and a real quantity field'),
            ('async function openProductPicker' in html and 'async function openFuelPicker' in html, 'pickers await SQLite data before rendering'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no fake/mock movement data'),
        ]

    if name == 'inventory-alerts.html':
        checks += [
            ('getStockAlertRecords' in html and 'resolveStockAlertRecord' in html, 'real alert read/resolve bridge contracts'),
            ('inventory-movements.html?product_id=' in html, 'restock action opens a real inventory movement'),
            ('stock_alerts' in html and 'SQLite' in html, 'SQLite-backed alert source'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no fake/mock alert data'),
        ]

    if name == 'deliveries.html':
        checks += [
            ('getLatestCustomerSaleForDelivery' in html and 'sale_id' in html, 'delivery is linked to an existing sale'),
            ('delete payload.sale_id' not in html, 'create payload preserves original sale reference'),
            ('idempotency_key' in html, 'delivery create idempotency key'),
            ('generateDeliveryManagementReport' in html and 'getDeliveryReportOptions' in html, 'real delivery report bridge contracts'),
            ('reportType' in html and 'reportDetailed' in html and 'reportCustomer' in html and 'reportSite' in html, 'dynamic report filters'),
            ('f_delivery_service_fee' in html and 'delivery_service_fee' in html, 'delivery service fee field'),
            ('vehiclePreview' in html and 'vehicle_photo' in html, 'vehicle image preview'),
            ('عميل غير مسجل' in html and 'party_id' in html, 'anonymous customer option without fake id'),
            ("$('saleIdGroup').style.display = 'block'" in html and "$('saleContextHelp').style.display = 'block'" in html and 'sale_id' in html, 'anonymous customer requires and exposes original sale id'),
            ('window.print' in html or 'printCurrentPage' in html, 'delivery report print contract'),
            (not any(x in html for x in ('Math.random(', 'Mock Data', 'Fake Data')), 'no fake/mock delivery data'),
        ]

    if name in {"receipts.html", "cash-movements.html", "expenses.html", "cash-deposits.html", "maintenance-requests.html", "maintenance-schedule.html"}:
        # Parse each inline JavaScript block with Node's parser; Android WebView
        # must never ship an HTML screen with a syntax error.
        script_tags = re.finditer(r'<script\b([^>]*)>(.*?)</script\s*>', html, re.I | re.S)
        inline_index = 0
        for script_match in script_tags:
            attrs, code = script_match.group(1), script_match.group(2)
            if re.search(r'\bsrc\s*=', attrs, re.I) or not code.strip():
                continue
            inline_index += 1
            try:
                syntax = subprocess.run(
                    ['node', '--check', '-'],
                    input=code,
                    text=True,
                    capture_output=True,
                    check=False,
                )
                ok = syntax.returncode == 0
                label = f'inline JavaScript syntax #{inline_index}'
                if not ok:
                    label += ': ' + (syntax.stderr.strip().splitlines()[-1] if syntax.stderr.strip() else 'node --check failed')
                checks.append((ok, label))
            except FileNotFoundError:
                checks.append((False, 'Node.js available for inline JavaScript syntax checks'))
    for ok, label in checks:
        print(f'{"PASS" if ok else "FAIL"} {name}: {label}')
        if not ok: failed += 1

# Security settings contract checks: these ensure all eight controls are wired
# to the native secure store/runtime and that both backup paths fail closed.
PROJECT_ROOT = Path(__file__).parent
SECURITY_CASES = {
    'security-panel': (
        PROJECT_ROOT / 'app/src/main/assets/screens/settings.html',
        [
            'requireDeviceUnlock', 'encryptStorage', 'biometricLockEnabled',
            'hideSensitiveData', 'autoLogoutMinutes', 'preventScreenshots',
            'secureBackupEnabled', 'pinCode',
            "if (key === 'pinCode')", 'تم تعيين PIN',
        ],
    ),
    'security-store': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/settings/security/SecuritySettingsStore.kt',
        [
            'SecurePreferences.open(appContext, PREFS_NAME)', 'PBKDF2WithHmacSHA256',
            'PBKDF2_ITERATIONS = 150_000', 'PBEKeySpec', 'PIN_HASH',
            'PIN_SALT', 'MessageDigest.isEqual', 'MAX_PIN_FAILURES = 5',
            'LOCKOUT_MS = 60_000L', 'fun exportPinCredential()', 'fun importPinCredential',
        ],
    ),
    'secure-preferences-engine': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/settings/security/SecurePreferences.kt',
        [
            '"AES/GCM/NoPadding"', '"AndroidKeyStore"', 'KeyGenParameterSpec.Builder',
            'cipher.updateAAD', 'decodeValues(decrypt(', 'readLegacyEncryptedPreferences',
            '@Suppress("DEPRECATION")', 'context.deleteSharedPreferences(name)',
            'writeExecutor.submit<Boolean>',
        ],
    ),
    'security-runtime': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt',
        [
            'saveSecuritySetting(db, key.trim(), value)', 'getAllSettingsMap().toMutableMap()',
            'WindowManager.LayoutParams.FLAG_SECURE', 'createConfirmDeviceCredentialIntent',
            'showBiometricPrompt(', 'securityIdleRunnable', 'forceSecurityLogout(',
            'Keep Remember-Me material intact', 'applySecurityRuntimeSettings(view)',
            'webView?.visibility = View.INVISIBLE', 'secureBackupRequired',
            'removeLegacySecuritySetting', 'removeLegacySystemSetting',
            'system_settings', 'بقيت نسخة غير مشفرة من إعداد الأمان في SQLite',
        ],
    ),
    'encrypted-settings-backup': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/settings/backup/JsonSettingsBackupManager.kt',
        [
            'secureBackupEnabled', 'requireNotNull(encryption)',
            'settings_backup_${System.currentTimeMillis()}.json.enc',
            'station-secure-settings', 'pinCredential', 'importPinCredential(restoredPin)',
            'decrypt(raw)', 'Backward compatibility for existing plain/encrypted',
        ],
    ),
    'encrypted-database-backup': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/settings/backup/FullDatabaseBackupManager.kt',
        [
            'station_full_database_backup_v1', 'AES/GCM/NoPadding',
            'fun createBackup(treeUri: Uri, encrypt: Boolean', 'decryptDatabaseStream',
            'verifySnapshot(staging)', 'endsWith(".db.enc"',
        ],
    ),
    'scheduled-backup-policy': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/settings/backup/FullDatabaseBackupWorker.kt',
        [
            'SecuritySettingsStore.open(applicationContext)', 'secureBackupRequired',
            'secureBackupRequired || isEnabled(database.getSetting("encryptBackup"), true)',
        ],
    ),
    'finance-period-permissions': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt',
        [
            'if (!checkPermission("accounting", "read")) return errorResponse("لا تملك صلاحية قراءة الفترات المحاسبية")',
            'if (!checkPermission("accounting", "update")) return errorResponse("لا تملك صلاحية إقفال الفترة المحاسبية")',
            'if (!checkPermission("accounting", "update")) return errorResponse("لا تملك صلاحية إعادة فتح الفترة المحاسبية")',
        ],
    ),
    'cash-deposits-protected-crud': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/SecurityValidator.kt',
        [
            '"fuel_sales", "payments", "cash_deposits", "invoices", "ledger"',
        ],
    ),
    'cash-deposits-ui-reversal-safe': (
        PROJECT_ROOT / 'app/src/main/assets/screens/cash-deposits.html',
        [
            '"updateMethod": ""', '"deleteMethod": "reverseCashDepositRecord"',
            'reverseCashDepositRecord', 'سيتم عكس القيد والإيداع',
        ],
    ),
    'finance-posting-lifecycle': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt',
        [
            'private fun postFinanceJournalLines',
            'fun addCashMovement(data: JSONObject, stationScopeId: Int, actorId: Long)',
            'fun addCashDeposit(data: JSONObject, stationScopeId: Int, actorId: Long)',
            'fun reverseCashDepositRecord(', 'fun addReceipt(data: JSONObject, stationScopeId: Int, actorId: Long)',
            'private fun postExpenseRecordWithinTransaction', 'fun approveExpenseRecord(',
            'fun voidReceiptRecord(', 'fun reverseCashMovementRecord(',
            'reversal_journal_entry_id', 'counter_account_id',
            'findFinancialIdempotency(db, "cash_movement"', 'reserveFinancialIdempotency(db, "cash_movement"',
            'completeFinancialIdempotency(db, "cash_movement"',
            'findFinancialIdempotency(db, "cash_deposit"', 'reserveFinancialIdempotency(db, "cash_deposit"',
            'completeFinancialIdempotency(db, "cash_deposit"',
            'findFinancialIdempotency(db, "receipt"', 'reserveFinancialIdempotency(db, "receipt"',
            'completeFinancialIdempotency(db, "receipt"',
            'findFinancialIdempotency(db, "expense"', 'reserveFinancialIdempotency(db, "expense"',
            'completeFinancialIdempotency(db, "expense"',
        ],
    ),
    'finance-bridge-safety': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt',
        [
            'fun getFinancialPostingAccounts(): String',
            'fun approveExpenseRecord(id: Long, jsonData: String)',
            'fun reverseCashDepositRecord(id: Long): String',
            'لا تملك صلاحية عكس الحركات النقدية',
            'تم تحديث البيانات الوصفية فقط؛ لا يمكن تعديل مبالغ الإيصال المرحّل',
        ],
    ),
    'maintenance-delete-station-scope': (
        PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/MainActivity.kt',
        [
            'id=? AND station_id=? AND is_deleted=0',
            'requireCurrentStationId(db, activity.currentUserId)',
        ],
    ),
}
# Protect the save path against a temporal-dead-zone regression: PIN UI handling
# may read verifiedLegacy only after per-key readback has populated that object.
security_settings_source = SECURITY_CASES['security-panel'][0].read_text(encoding='utf-8', errors='replace')
verified_legacy_declaration = security_settings_source.find('const verifiedLegacy = {}')
pin_clear_block = security_settings_source.find('PIN verification is complete')
if verified_legacy_declaration < 0 or pin_clear_block < verified_legacy_declaration:
    print('FAIL security-panel: PIN UI is cleared only after verifiedLegacy is initialized and verified')
    failed += 1
else:
    print('PASS security-panel: PIN UI is cleared only after verifiedLegacy is initialized and verified')

for case_name, (case_path, tokens) in SECURITY_CASES.items():
    if not case_path.exists():
        print(f'FAIL {case_name}: source file missing ({case_path.relative_to(PROJECT_ROOT)})')
        failed += 1
        continue
    source = case_path.read_text(encoding='utf-8', errors='replace')
    for token in tokens:
        ok = token in source
        print(f'{"PASS" if ok else "FAIL"} {case_name}: {token}')
        if not ok:
            failed += 1

# Keep SQLite delivery schema checks version-aware and tied to the actual migration contract.
DATABASE_HELPER_PATH = PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'
if not DATABASE_HELPER_PATH.exists():
    print('FAIL deliveries-sqlite-schema: DatabaseHelper.kt is missing')
    failed += 1
else:
    database_helper_source = DATABASE_HELPER_PATH.read_text(encoding='utf-8', errors='replace')
    version_match = re.search(r'const val VERSION = ([0-9]+)', database_helper_source)
    schema_version_ok = bool(version_match and int(version_match.group(1)) >= 51)
    delivery_schema_checks = [
        (schema_version_ok, 'database schema version includes delivery station-scope migration (v51+)'),
        ('station_id INTEGER NOT NULL DEFAULT 0' in database_helper_source, 'fresh deliveries schema includes station_id'),
        ('ensureColumn(db, "deliveries", "station_id", "INTEGER NOT NULL DEFAULT 0")' in database_helper_source, 'existing deliveries tables receive station_id'),
        ('deliveryStationSources' in database_helper_source and 'UPDATE deliveries SET station_id=COALESCE(' in database_helper_source, 'legacy delivery station ownership is backfilled'),
        ('idx_deliveries_station_date' in database_helper_source, 'station/date/deleted index exists'),
        ('idx_deliveries_station_status' in database_helper_source, 'station/status/deleted index exists'),
        ('idx_deliveries_station_sale' in database_helper_source, 'station/sale/deleted index exists'),
        ('idx_deliveries_station_driver_status' in database_helper_source, 'station/driver/status/deleted index exists'),
        ('WHERE d.station_id=? AND d.driver_id=? AND d.is_deleted=0 AND d.status <> \'cancelled\'' in database_helper_source, 'driver previous-delivery lookup is station-scoped'),
        ('s.station_id=d.station_id' in database_helper_source, 'delivery SMS/history joins require matching station ownership'),
        ('columns = listOf("station_id", "sale_id"' in database_helper_source, 'generic delivery CRUD persists and filters by station'),
        ('put("station_id", stationId)' in database_helper_source, 'legacy SMS delivery rows persist station ownership'),
        ('put("station_id", stationScopeId)' in database_helper_source, 'new delivery rows persist the authenticated station'),
    ]
    for ok, label in delivery_schema_checks:
        print(f'{"PASS" if ok else "FAIL"} deliveries-sqlite-schema: {label}')
        if not ok:
            failed += 1

# Execute the HTML/JavaScript -> Android Bridge -> SQLite lookup contract checks.
bridge_contract_test = PROJECT_ROOT / 'app' / 'src' / 'test' / 'js' / 'delivery-lookup-bridge-contract.test.js'
if not bridge_contract_test.exists():
    print('FAIL delivery lookup bridge integration: test runner missing')
    failed += 1
else:
    bridge_contract = subprocess.run(
        ['node', str(bridge_contract_test)],
        cwd=PROJECT_ROOT,
        check=False,
    )
    if bridge_contract.returncode != 0:
        print(f'FAIL delivery lookup bridge integration: runner exited {bridge_contract.returncode}')
        failed += 1

# Verify the catalogue and executable Robolectric acceptance runner for the 200 custody/workshop cases.
# This is a readiness check only; :app:testDebugUnitTest executes the actual SQLite workflows.
preflight_script = PROJECT_ROOT / 'all-test' / 'custody_workshop_preflight.py'
if not preflight_script.exists():
    print('FAIL custody/workshop preflight: runner missing')
    failed += 1
else:
    preflight = subprocess.run(
        [sys.executable, str(preflight_script), '--report', '/tmp/custody-workshop-preflight.json'],
        cwd=PROJECT_ROOT,
        check=False,
    )
    if preflight.returncode != 0:
        print(f'FAIL custody/workshop preflight: runner exited {preflight.returncode}')
        failed += 1

# Run the SQLite/business-day integration here. Responsive viewport acceptance
# has its own workflow step after setup-chrome installs and exports CHROME_BIN;
# running it here would launch before that dependency is available.
acceptance_name = 'business-day SQLite integration'
acceptance_script = PROJECT_ROOT / 'business_day_boundary_integration_test.py'
if not acceptance_script.exists():
    print(f'FAIL {acceptance_name}: runner missing')
    failed += 1
else:
    acceptance = subprocess.run(
        [sys.executable, str(acceptance_script)],
        cwd=PROJECT_ROOT,
        check=False,
    )
    if acceptance.returncode != 0:
        print(f'FAIL {acceptance_name}: runner exited {acceptance.returncode}')
        failed += 1


# Module 006 report predicates must be enforced by SQLite before paging.
module006_db_path = PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'
if not module006_db_path.exists():
    print('FAIL module-006-report-filters: DatabaseHelper.kt missing')
    failed += 1
else:
    module006_db = module006_db_path.read_text(encoding='utf-8', errors='replace')
    module006_contracts = [
        ('private fun appendModule006OperationalFilters' in module006_db, 'shared SQLite report-filter builder exists'),
        (module006_db.count('appendModule006OperationalFilters(screenKey, params, where, args)') == 2, 'list and count queries apply identical report predicates'),
        ('positiveId("fuel_type_id")' in module006_db, 'tank reports filter by fuel type'),
        ('positiveId("tank_id")' in module006_db and 'manufacturer' in module006_db and 'business_date' in module006_db, 'pump reports filter tank, manufacturer and Aden business-day maintenance'),
        ('"level_status"' in module006_db and '"alert_status"' in module006_db and '"difference_status"' in module006_db, 'tank-level reports apply level, alert and variance filters'),
        ('"density_min"' in module006_db and '"density_max"' in module006_db and '"temperature_min"' in module006_db and '"temperature_max"' in module006_db, 'quality reports apply numeric ranges in SQLite'),
        ('"quality_filter"' in module006_db and 'params.optString("result", params.optString("status", ""))' in module006_db, 'quality result filters accept the screen payload contract'),
        ('"correction_min"' in module006_db and '"correction_max"' in module006_db and '"error_status"' in module006_db, 'calibration reports apply correction and error filters'),
        ('"tanks", "pumps" -> "installation_date"' in module006_db, 'tank and pump date filters use installation_date'),
    ]
    for ok, label in module006_contracts:
        print(f'{"PASS" if ok else "FAIL"} module-006-report-filters: {label}')
        if not ok: failed += 1

module006_screens = {
    'tanks.html': ['fuel_type_id:', 'operational:Tank'],
    'pumps.html': ['tank_id: filters.tank', 'manufacturer: filters.manufacturer', 'business_date: businessDayDate()'],
    'tank-filling.html': ['tank_id:', 'reading_type:', 'level_status:', 'alert_status:', 'difference_status:'],
    'quality-checks.html': ['refill_id:', 'result:', 'density_min:', 'density_max:', 'temperature_min:', 'temperature_max:', 'quality_filter:'],
    'equipment-calibration.html': ['entity_type:', 'technician:', 'certificate_number:', 'correction_min:', 'correction_max:', 'error_status:'],
}
for screen_name, tokens in module006_screens.items():
    screen_path = PROJECT_ROOT / 'app/src/main/assets/screens' / screen_name
    if not screen_path.exists():
        print(f'FAIL module-006-screen-contract: {screen_name} missing')
        failed += 1
        continue
    screen_source = screen_path.read_text(encoding='utf-8', errors='replace')
    for token in tokens:
        ok = token in screen_source
        print(f'{"PASS" if ok else "FAIL"} module-006-screen-contract: {screen_name} contains {token}')
        if not ok: failed += 1


# Inventory movement audit events must be written to the immutable SQLite audit log
# in the same transaction as the underlying product/fuel stock mutation.
inventory_db_path = PROJECT_ROOT / 'app/src/main/java/com/aistudio/dieselstationsms/kxmpzq/DatabaseHelper.kt'
if not inventory_db_path.exists():
    print('FAIL inventory-movement-audit: DatabaseHelper.kt missing')
    failed += 1
else:
    inventory_db = inventory_db_path.read_text(encoding='utf-8', errors='replace')
    inventory_audit_contracts = [
        ('put("table_name", "inventory_movements")' in inventory_db and 'put("record_id", id)' in inventory_db, 'product movements emit a linked audit event'),
        ('put("table_name", "tank_ledger")' in inventory_db and 'put("current_quantity", after)' in inventory_db, 'manual fuel movements emit before/after tank balances'),
        ('put("old_row_json"' in inventory_db and 'put("new_row_json"' in inventory_db, 'audit events preserve before/after snapshots'),
        ('db.insertOrThrow("audit_logs"' in inventory_db, 'audit persistence failure aborts the stock transaction'),
        ('CREATE TRIGGER IF NOT EXISTS trg_audit_logs_no_update' in inventory_db and 'CREATE TRIGGER IF NOT EXISTS trg_audit_logs_no_delete' in inventory_db, 'audit log remains append-only'),
    ]
    for ok, label in inventory_audit_contracts:
        print(f'{"PASS" if ok else "FAIL"} inventory-movement-audit: {label}')
        if not ok: failed += 1

# Shift lifecycle and dip-reading changes must have atomic, immutable audit records.
shift_audit_contracts = [
    ('fun closeShift(' in inventory_db and 'put("table_name", "shifts")' in inventory_db and 'put("action_type", "UPDATE")' in inventory_db, 'shift closure records before/after snapshots'),
    ('fun deleteShift(' in inventory_db and 'put("action_type", "DELETE")' in inventory_db and 'put("deleted_by", deletedBy)' in inventory_db, 'shift soft deletion records actor and prior state'),
    ('fun insertDipReading(' in inventory_db and 'db.beginTransaction()' in inventory_db[inventory_db.find('fun insertDipReading('):inventory_db.find('// دوال البنوك') ] and 'put("table_name", "tank_dip_readings")' in inventory_db, 'dip reading and its audit event share one SQLite transaction'),
    ('db.insertOrThrow("audit_logs"' in inventory_db, 'audit insert failure aborts source operation'),
]
for ok, label in shift_audit_contracts:
    print(f'{"PASS" if ok else "FAIL"} shift-audit: {label}')
    if not ok: failed += 1

fixed_assets_source = (ROOT / 'fixed-assets.html').read_text(encoding='utf-8', errors='replace')
fixed_tools_start = fixed_assets_source.find('const BOTTOM_TOOLS')
fixed_tools_end = fixed_assets_source.find('/* الحقول المرجعية', fixed_tools_start)
fixed_tools = fixed_assets_source[fixed_tools_start:fixed_tools_end] if fixed_tools_start >= 0 and fixed_tools_end > fixed_tools_start else ''
for ok, label in [
    (fixed_assets_source.index('data-action="refresh"') < fixed_assets_source.index('data-action="add"') and 'case \'add\': openForm(null); break;' in fixed_assets_source, 'fixed-assets add action follows refresh in sidebar'),
    ('{ id: "add"' not in fixed_tools and '{ id: "tree"' not in fixed_tools, 'fixed-assets add and tree actions are absent from bottom navigation'),
]:
    print(f'{"PASS" if ok else "FAIL"} fixed-assets-navigation: {label}')
    if not ok: failed += 1

maintenance_log_source = (ROOT / 'maintenance-log.html').read_text(encoding='utf-8', errors='replace')
for ok, label in [
    ('requestRowId' in maintenance_log_source and 'state.requestRows=rowsOf(v).filter' in maintenance_log_source, 'maintenance log builds linked-request options from SQLite rows'),
    ('requestLoadError' in maintenance_log_source and 'لا توجد طلبات صيانة مسجلة' in maintenance_log_source, 'maintenance log shows empty/error states instead of a blank selector'),
]:
    print(f'{"PASS" if ok else "FAIL"} maintenance-log-reference: {label}')
    if not ok: failed += 1

deleted_asset_screen = ROOT / 'assets-v12.html'
main_menu_source = (ROOT.parent / 'main.html').read_text(encoding='utf-8', errors='replace')
inventory_builder = (PROJECT_ROOT / 'build-module-inventory.js').read_text(encoding='utf-8', errors='replace')
if deleted_asset_screen.exists() or 'screens/assets-v12.html' in main_menu_source or 'إدارة الأصول V12' in main_menu_source or 'assets-v12.html' in inventory_builder:
    print('FAIL assets-v12-removal: obsolete screen file or route remains')
    failed += 1
else:
    print('PASS assets-v12-removal: obsolete screen file, menu route and inventory route are absent')

if failed:
    raise SystemExit(f'{failed} screen/security smoke checks failed')
print(f'All screen and security smoke checks passed: {len(CASES)} screens, {len(SECURITY_CASES)} security contracts. Acceptance preflight status is reported separately above.')
