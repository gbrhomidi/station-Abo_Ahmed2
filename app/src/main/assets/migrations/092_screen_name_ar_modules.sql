-- V91 -> V92. screen_name_ar is added by DatabaseHelper only after a PRAGMA table_info guard:
-- ALTER TABLE screens ADD COLUMN screen_name_ar TEXT DEFAULT NULL;
-- SQLite does not support portable ALTER TABLE ADD COLUMN IF NOT EXISTS.
-- The module catalogue statements below are safe to execute repeatedly.
CREATE TABLE IF NOT EXISTS modules (
 module_key TEXT PRIMARY KEY NOT NULL, module_name_ar TEXT NOT NULL,
 module_name_en TEXT, is_active INTEGER NOT NULL DEFAULT 1, sort_order INTEGER NOT NULL DEFAULT 0
);
INSERT OR IGNORE INTO modules(module_key,module_name_ar,module_name_en,is_active,sort_order) VALUES
('security','الأمان والمصادقة','security',1,0),('admin','الإدارة الأساسية','admin',1,1),
('parties','الأطراف والعملاء','parties',1,2),('vehicles','المركبات والسائقين','vehicles',1,3),
('products','المنتجات والوقود','products',1,4),('tanks','الخزانات والمضخات','tanks',1,5),
('inventory','المخزون والمستودعات','inventory',1,6),('sales','المبيعات والورديات','sales',1,7),
('finance','المالية والحسابات','finance',1,8),('hr','الموارد البشرية','hr',1,9),
('assets','الأصول والصيانة','assets',1,10),('notifications','الإشعارات والرسائل','notifications',1,11),
('reports','التقارير والتحليلات','reports',1,12),('system','النظام والسجلات','system',1,13),
('sync','المزامنة والنسخ الاحتياطي','sync',1,14),('printing','الطباعة والقوالب','printing',1,15),
('ai','المساعد الذكي','ai',1,16);
