#!/bin/sh
# Fails when host tests could reach the real OS or network (RULE-002, ADR-0005
# rule 3, SPEC-001 AC-15, SPEC-002 AC-17, SPEC-003 AC-16, SPEC-004 AC-11,
# SPEC-005 AC-9, SPEC-006 AC-9, SPEC-007 AC-18, SPEC-008 AC-14, SPEC-009 AC-20,
# SPEC-010 AC-11, SPEC-011 AC-16):
#   - no package with tests may depend, directly or indirectly, on internal/adapters/;
#   - no test file may open a real socket.
# Runs from scripts/verify.sh through LINT_CMD in scripts/verify.conf.
set -eu

cd "$(dirname "$0")/../host-windows"

# GOOS=windows so that adapters behind build tags are seen on any system.
packages=$(GOOS=windows go list -f '{{if or .TestGoFiles .XTestGoFiles}}{{.ImportPath}}{{end}}' ./...)
if [ -z "$packages" ]; then
    echo "check-test-deps: nenhum pacote com testes encontrado" >&2
    exit 1
fi
# shellcheck disable=SC2086 # one argument per package
deps=$(GOOS=windows go list -deps -test $packages)

if printf '%s\n' "$deps" | grep -E '/internal/adapters/'; then
    echo "check-test-deps: um teste depende de um adaptador real (acima)" >&2
    exit 1
fi

if grep -rnE --include='*_test.go' '\b(net|tls)\.(Listen[A-Za-z]*|Dial[A-Za-z]*)\(' .; then
    echo "check-test-deps: um teste abre rede real (acima); use net.Pipe" >&2
    exit 1
fi
