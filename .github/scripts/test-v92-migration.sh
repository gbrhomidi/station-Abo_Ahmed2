#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
MIGRATION="$ROOT/app/src/main/assets/migrations/092_screen_name_ar_modules.sql"
TMP_DIR="$(mktemp -d)"
DB="$TMP_DIR/legacy-v91.db"
trap 'rm -rf "$TMP_DIR"' EXIT

command -v sqlite3 >/dev/null 2>&1 || {
  echo "sqlite3 CLI is required on the CI runner" >&2
  exit 1
}

sqlite3 "$DB" <<'SQL'
CREATE TABLE screens (
  id INTEGER PRIMARY KEY AUTOINCREMENT,
  uuid TEXT UNIQUE NOT NULL,
  screen_name TEXT UNIQUE NOT NULL,
  module TEXT,
  description TEXT,
  is_active INTEGER DEFAULT 1,
  archived INTEGER DEFAULT 0,
  created_at DATETIME DEFAULT CURRENT_TIMESTAMP
);
INSERT INTO screens(uuid, screen_name, module, description)
VALUES ('legacy-v91-uuid', 'legacy_screen', 'security', 'legacy description');
PRAGMA user_version = 91;
SQL

ensure_arabic_column() {
  if ! sqlite3 "$DB" "PRAGMA table_info(screens);" | awk -F'|' '$2 == "screen_name_ar" { found=1 } END { exit !found }'; then
    sqlite3 "$DB" "ALTER TABLE screens ADD COLUMN screen_name_ar TEXT DEFAULT NULL;"
  fi
}

ensure_arabic_column
sqlite3 "$DB" < "$MIGRATION"
FIRST="$(sqlite3 "$DB" "SELECT (SELECT COUNT(*) FROM modules), (SELECT COUNT(*) FROM modules WHERE module_name_ar IS NULL OR TRIM(module_name_ar)=''), (SELECT COUNT(*) FROM screens WHERE screen_name='legacy_screen' AND module='security' AND description='legacy description' AND screen_name_ar IS NULL);")"

ensure_arabic_column
sqlite3 "$DB" < "$MIGRATION"
SECOND="$(sqlite3 "$DB" "SELECT (SELECT COUNT(*) FROM modules), (SELECT COUNT(*) FROM modules WHERE module_name_ar IS NULL OR TRIM(module_name_ar)=''), (SELECT COUNT(*) FROM screens WHERE screen_name='legacy_screen' AND module='security' AND description='legacy description' AND screen_name_ar IS NULL);")"

echo "SQLite CLI migration pass 1: $FIRST"
echo "SQLite CLI migration pass 2: $SECOND"
test "$FIRST" = "17|0|1"
test "$SECOND" = "$FIRST"
echo "PASS: V91->V92 migration is idempotent; 17 canonical modules; Arabic labels complete; legacy screen row preserved."
