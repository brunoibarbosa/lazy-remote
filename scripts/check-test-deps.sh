#!/bin/sh
# Fails when host tests could reach the real OS or network, or when the Wails library leaves its adapter (RULE-002,
# ADR-0005 rule 3, ADR-0016, SPEC-001 AC-15, SPEC-002 AC-17, SPEC-003 AC-16, SPEC-004 AC-11, SPEC-005 AC-9,
# SPEC-006 AC-9, SPEC-007 AC-18, SPEC-008 AC-14, SPEC-009 AC-20, SPEC-010 AC-11, SPEC-011 AC-16, SPEC-012 AC-37,
# SPEC-014 AC-25):
#   - no package with tests may depend, directly or indirectly, on internal/adapters/;
#   - only internal/adapters/wailsui imports the Wails, and only it and cmd/lazyremote-host depend on it;
#   - no test file may open a real socket;
#   - no test file may use the configuration folder, the data folder or the registry of the user.
# Runs from scripts/verify.sh through LINT_CMD in scripts/verify.conf.
set -eu

cd "$(dirname "$0")/../host-windows"

# go list sees what the product is made of: GOOS=windows shows the adapters behind build tags on any system, and the
# program is always built with -tags production.
list() {
    GOOS=windows go list -tags production "$@"
}

packages=$(list -f '{{if or .TestGoFiles .XTestGoFiles}}{{.ImportPath}}{{end}}' ./...)
if [ -z "$packages" ]; then
    echo "check-test-deps: nenhum pacote com testes encontrado" >&2
    exit 1
fi
# shellcheck disable=SC2086 # one argument per package
deps=$(list -deps -test $packages)

if printf '%s\n' "$deps" | grep -E '/internal/adapters/'; then
    echo "check-test-deps: um teste depende de um adaptador real (acima)" >&2
    exit 1
fi

module=$(go list -m)
adapter=$module/internal/adapters/wailsui
program=$module/cmd/lazyremote-host

# One line for each package: its path, and then what its code and its tests import.
template='{{.ImportPath}}{{range .Imports}} {{.}}{{end}}'
template="$template{{range .TestImports}} {{.}}{{end}}{{range .XTestImports}} {{.}}{{end}}"
imports=$(list -f "$template" ./...)
others='$1 != ui && / github\.com\/wailsapp\// { print $1 }'
direct=$(printf '%s\n' "$imports" | awk -v ui="$adapter" "$others")
if [ -n "$direct" ]; then
    printf '%s\n' "$direct"
    echo "check-test-deps: só internal/adapters/wailsui pode importar o Wails (acima, quem mais importa)" >&2
    exit 1
fi

# The same with all that each package depends on, so that no other one reaches the Wails through the adapter.
all=$(list -f '{{.ImportPath}}{{range .Deps}} {{.}}{{end}}' ./...)
others='$1 != ui && $1 != app && / github\.com\/wailsapp\// { print $1 }'
indirect=$(printf '%s\n' "$all" | awk -v ui="$adapter" -v app="$program" "$others")
if [ -n "$indirect" ]; then
    printf '%s\n' "$indirect"
    echo "check-test-deps: só o adaptador wailsui e cmd/lazyremote-host podem depender do Wails (acima, outros)" >&2
    exit 1
fi

if grep -rnE --include='*_test.go' '\b(net|tls)\.(Listen[A-Za-z]*|Dial[A-Za-z]*)\(' .; then
    echo "check-test-deps: um teste abre rede real (acima); use net.Pipe" >&2
    exit 1
fi

# Tests take folders from t.TempDir() and the registry from fakes: the real ones belong to who is at the computer.
folders='\bos\.User(Config|Cache|Home)Dir\b|"(LOCAL)?APPDATA"|(Getenv|LookupEnv|ExpandEnv)\([^)]*APPDATA'
registry='windows/registry"|advapi32|\bsyscall\.Reg[A-Z]'
if grep -rnE --include='*_test.go' "$folders|$registry" .; then
    echo "check-test-deps: um teste usa uma pasta ou o registro do usuário (acima); use t.TempDir() e dublês" >&2
    exit 1
fi
