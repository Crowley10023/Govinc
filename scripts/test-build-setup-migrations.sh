#!/bin/bash
set -euo pipefail

cd "$(dirname "$0")/.."
source ./build-setup.sh

log_file=$(mktemp)
trap 'rm -f "$log_file"' EXIT

comment_metadata="varchar:4096"
macro_metadata="enum"
macro_table_count="1"
fail_at=""

mysql() {
    case "$*" in
        *"--batch --skip-column-names"*) ;;
        *) echo "Missing mysql output options"; return 1 ;;
    esac
    if [ "$fail_at" = "mysql" ]; then echo "mysql failed"; return 1; fi
    echo "varchar:4096"
}

timeout() {
    shift
    "$@"
}

output=$(execute_mysql_with_config localhost 3306 user password "SELECT test")
if [ "$output" != "varchar:4096" ]; then echo "Unexpected mysql output: $output" >&2; exit 1; fi
fail_at="mysql"
if output=$(execute_mysql_with_config localhost 3306 user password "SELECT test"); then
    echo "Expected mysql command failure" >&2
    exit 1
fi
if [ "$output" != "mysql failed" ]; then echo "Missing mysql error: $output" >&2; exit 1; fi
fail_at=""

execute_mysql_with_config() {
    local sql="$5"
    case "$sql" in
        *"TABLE_NAME = 'assessment_control_answer'"*)
            echo "inspect:comment" >> "$log_file"
            if [ "$fail_at" = "inspect-comment" ]; then echo "metadata query failed"; return 1; fi
            printf '%s\n' "$comment_metadata"
            ;;
        *"TABLE_NAME = 'macro_steps' AND COLUMN_NAME = 'type'"*)
            echo "inspect:macro" >> "$log_file"
            if [ "$fail_at" = "inspect-macro" ]; then echo "metadata query failed"; return 1; fi
            printf '%s\n' "$macro_metadata"
            ;;
        *"INFORMATION_SCHEMA.TABLES"*)
            echo "inspect:macro-table" >> "$log_file"
            printf '%s\n' "$macro_table_count"
            ;;
        *"ALTER TABLE assessment_control_answer MODIFY COLUMN"*)
            echo "alter:comment" >> "$log_file"
            if [ "$fail_at" = "alter-comment" ]; then echo "comment alter failed"; return 1; fi
            ;;
        *"ALTER TABLE macro_steps MODIFY COLUMN"*)
            echo "alter:macro" >> "$log_file"
            if [ "$fail_at" = "alter-macro" ]; then echo "macro alter failed"; return 1; fi
            ;;
        *) echo "Unexpected SQL: $sql" >&2; return 1 ;;
    esac
}

set_db_schema_version() {
    echo "save:$6" >> "$log_file"
    if [ "$fail_at" = "save-$6" ]; then return 1; fi
}

assert_operations() {
    local actual
    actual=$(grep -E '^(inspect|alter|save):' "$log_file" || true)
    if [ "$actual" != "$1" ]; then
        printf 'Expected:\n%s\nActual:\n%s\n' "$1" "$actual" >&2
        exit 1
    fi
}

reset_case() {
    : > "$log_file"
    comment_metadata="varchar:4096"
    macro_metadata="enum"
    macro_table_count="1"
    fail_at=""
}

run_migration() {
    perform_external_migration_to_latest localhost 3306 user password database "$1" "$2" >/dev/null
}

reset_case
run_migration 1.5 "$(extract_latest_schema_version)"
assert_operations $'inspect:comment\nalter:comment\nsave:1.6\ninspect:macro\nalter:macro\nsave:1.7'

reset_case
comment_metadata="text:65535"
macro_metadata="varchar"
run_migration 1.5 1.7
assert_operations $'inspect:comment\nsave:1.6\ninspect:macro\nsave:1.7'

reset_case
comment_metadata="varchar:12000"
macro_metadata=""
macro_table_count="0"
run_migration 1.5 1.7
assert_operations $'inspect:comment\nsave:1.6\ninspect:macro\ninspect:macro-table\nsave:1.7'

reset_case
run_migration 1.6 1.7
assert_operations $'inspect:macro\nalter:macro\nsave:1.7'

reset_case
fail_at="alter-comment"
if run_migration 1.5 1.7 2>/dev/null; then echo "Expected comment ALTER failure" >&2; exit 1; fi
assert_operations $'inspect:comment\nalter:comment'

reset_case
fail_at="alter-macro"
if run_migration 1.5 1.7 2>/dev/null; then echo "Expected macro ALTER failure" >&2; exit 1; fi
assert_operations $'inspect:comment\nalter:comment\nsave:1.6\ninspect:macro\nalter:macro'

reset_case
fail_at="save-1.6"
if run_migration 1.5 1.7 2>/dev/null; then echo "Expected version update failure" >&2; exit 1; fi
assert_operations $'inspect:comment\nalter:comment\nsave:1.6'

reset_case
fail_at="inspect-comment"
if run_migration 1.5 1.7 2>/dev/null; then echo "Expected metadata query failure" >&2; exit 1; fi
assert_operations 'inspect:comment'

reset_case
fail_at="inspect-macro"
if run_migration 1.6 1.7 2>/dev/null; then echo "Expected macro metadata failure" >&2; exit 1; fi
assert_operations 'inspect:macro'

reset_case
fail_at="save-1.7"
if run_migration 1.6 1.7 2>/dev/null; then echo "Expected version update failure" >&2; exit 1; fi
assert_operations $'inspect:macro\nalter:macro\nsave:1.7'

reset_case
comment_metadata=""
if run_migration 1.5 1.7 2>/dev/null; then echo "Expected missing comment failure" >&2; exit 1; fi
assert_operations 'inspect:comment'

reset_case
macro_metadata=""
if run_migration 1.6 1.7 2>/dev/null; then echo "Expected missing macro column failure" >&2; exit 1; fi
assert_operations $'inspect:macro\ninspect:macro-table'

echo "Build setup migration tests passed."
