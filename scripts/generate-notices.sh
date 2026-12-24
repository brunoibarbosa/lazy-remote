#!/bin/sh
# Generates THIRD_PARTY_NOTICES.md from the dependencies shipped with the product: the ones compiled
# into the host executable (go-licenses) and the ones packed in the app's release build (Gradle).
#
#   sh scripts/generate-notices.sh
#
# Run it on Windows (Git Bash): the host report follows the current system. Needs Go, JDK 17
# (JAVA_HOME) and the Android SDK (ANDROID_HOME). Licences outside the permissive list are printed
# at the end: they need the maintainer's decision before a release.
set -eu

cd "$(dirname "$0")/.."
root=$(pwd)

fail() {
    echo "generate-notices: $1" >&2
    exit 1
}

tmp_dir=$(mktemp -d)
host_pid=
app_pid=
trap 'rm -rf "$tmp_dir"' 0
trap 'kill $host_pid $app_pid 2>/dev/null; exit 1' HUP INT TERM

tab=$(printf '\t')

# Host: one tab separated line per module, then the licence texts, which MIT and BSD require to
# reproduce.
cat > "$tmp_dir/host.tpl" <<'TPL'
{{range .}}{{.Name}}	{{.Version}}	{{.LicenseName}}	{{.LicenseURL}}
{{end}}@@texts
{{range .}}
### {{.Name}} {{.Version}}

```text
{{or .LicenseText "@@missing"}}
```
{{end}}
TPL
(
    cd host-windows
    go run github.com/google/go-licenses/v2@v2.0.1 report ./cmd/lazyremote-host \
        --ignore lazy-remote --template "$tmp_dir/host.tpl"
) > "$tmp_dir/host.out" 2> "$tmp_dir/host.log" &
host_pid=$!

app_csv="$root/android-app/app/build/reports/licenses/licenseReleaseReport.csv"
rm -f "$app_csv"
(
    cd android-app
    ./gradlew --console=plain --quiet :app:licenseReleaseReport
) > "$tmp_dir/app.log" 2>&1 &
app_pid=$!

wait_for() {
    if ! wait "$2"; then
        cat "$3" >&2
        echo "generate-notices: falhou: $1" >&2
        return 1
    fi
}
failed=0
wait_for "relatório do host" "$host_pid" "$tmp_dir/host.log" || failed=1
wait_for "relatório do app" "$app_pid" "$tmp_dir/app.log" || failed=1
[ "$failed" -eq 0 ] || exit 1

# From here on, each step writes its own file: in a pipeline only the last command can fail the script.
tr -d '\r' < "$tmp_dir/host.out" > "$tmp_dir/host.txt"
awk '/^@@texts$/ { exit } NF' "$tmp_dir/host.txt" > "$tmp_dir/host-modules.tsv"
awk 'texts { print } /^@@texts$/ { texts = 1 }' "$tmp_dir/host.txt" > "$tmp_dir/host-licences.md"
[ -s "$tmp_dir/host-modules.tsv" ] || fail "nenhuma dependência encontrada no programa do Windows"
[ -s "$tmp_dir/host-licences.md" ] || fail "relatório do host sem os textos das licenças"
missing=$(awk '/^### / { name = substr($0, 5) } /^@@missing$/ { print name }' "$tmp_dir/host-licences.md")
[ -z "$missing" ] || fail "sem o texto da licença: $missing"

# The Go runtime and standard library are part of the executable, but go-licenses skips them.
go_root=$(cd host-windows && go env GOROOT)
go_version=$(cd host-windows && go env GOVERSION)
go_version=${go_version#go}
[ -s "$go_root/LICENSE" ] || fail "sem o texto da licença do Go em $go_root"
{
    printf 'Go (runtime e biblioteca padrão)\t%s\tBSD-3-Clause\thttps://go.dev/LICENSE\n' "$go_version"
    cat "$tmp_dir/host-modules.tsv"
} > "$tmp_dir/host-unsorted.tsv"
sort -f "$tmp_dir/host-unsorted.tsv" > "$tmp_dir/host.tsv"
{
    printf '\n### Go %s\n\n```text\n' "$go_version"
    tr -d '\r' < "$go_root/LICENSE"
    printf '```\n'
    cat "$tmp_dir/host-licences.md"
} > "$tmp_dir/host-unspaced.md"
cat -s "$tmp_dir/host-unspaced.md" > "$tmp_dir/host-texts.md"

# App: the CSV report becomes the same tab separated format.
tr -d '\r' < "$app_csv" > "$tmp_dir/app.csv"
awk '
function split_csv(line, f,    n, i, c, quoted, cur) {
    n = 1; cur = ""; quoted = 0
    for (i = 1; i <= length(line); i++) {
        c = substr(line, i, 1)
        if (quoted) {
            if (c != "\"") cur = cur c
            else if (substr(line, i + 1, 1) == "\"") { cur = cur "\""; i++ }
            else quoted = 0
        } else if (c == "\"") quoted = 1
        else if (c == ",") { f[n++] = cur; cur = "" }
        else cur = cur c
    }
    f[n] = cur
    return n
}
{
    record = (pending == "") ? $0 : pending "\n" $0
    copy = record
    if (gsub(/"/, "", copy) % 2) { pending = record; next }
    pending = ""
    n = split_csv(record, field)
    if (!header) {
        for (i = 1; i <= n; i++) column[field[i]] = i
        if (!("dependency" in column) || !("licenses" in column) || !("license urls" in column)) {
            print "generate-notices: colunas inesperadas no relatório do app" > "/dev/stderr"
            exit 1
        }
        header = 1
        next
    }
    parts = split(field[column["dependency"]], id, ":")
    name = id[1] ":" id[2]
    version = (parts >= 3) ? id[3] : "?"
    licence = field[column["licenses"]]
    gsub(/The Apache (Software )?License, Version 2\.0|Apache 2\.0/, "Apache-2.0", licence)
    gsub(/, */, ", ", licence)
    if (licence == "") licence = "Desconhecida"
    printf "%s\t%s\t%s\t%s\n", name, version, licence, field[column["license urls"]]
}
END {
    if (pending != "") {
        print "generate-notices: relatório do app cortado no meio de um campo" > "/dev/stderr"
        exit 1
    }
}' "$tmp_dir/app.csv" > "$tmp_dir/app-unsorted.tsv"
sort -f "$tmp_dir/app-unsorted.tsv" > "$tmp_dir/app.tsv"
[ -s "$tmp_dir/app.tsv" ] || fail "nenhuma dependência encontrada no aplicativo"

table() {
    printf '| Componente | Versão | Licença |\n|---|---|---|\n'
    awk -F "$tab" '{ printf "| `%s` | %s | %s |\n", $1, $2, $3 }' "$1"
}

summary() {
    printf '| Licença | Windows | App | Texto |\n|---|---|---|---|\n'
    awk -F "$tab" '
        { total[$3]++; count[$3, FILENAME ~ /host\.tsv$/]++; if (!($3 in url)) url[$3] = $4 }
        END {
            for (licence in total) {
                links = url[licence]
                gsub(/,/, ">, <", links)
                text = count[licence, 1] ? "Reproduzido abaixo" : "<" links ">"
                printf "| %s | %d | %d | %s |\n", licence, count[licence, 1], count[licence, 0], text
            }
        }' "$tmp_dir/host.tsv" "$tmp_dir/app.tsv" | sort -f
}

{
    cat <<TEXT
# Avisos de terceiros — Lazy Remote

<!-- Gerado por scripts/generate-notices.sh. Não edite à mão. -->

O Lazy Remote é distribuído sob a [licença MIT](LICENSE). Os componentes abaixo vão dentro do programa do Windows ou do
aplicativo Android e mantêm as próprias licenças. Ferramentas de desenvolvimento, teste e build ficam de fora.

Gerado em $(date +%Y-%m-%d) com \`sh scripts/generate-notices.sh\`.

## Resumo por licença

TEXT
    summary
    printf '\n## Programa do Windows\n\n'
    table "$tmp_dir/host.tsv"
    printf '\n## Aplicativo Android\n\n'
    table "$tmp_dir/app.tsv"
    printf '\n## Textos das licenças do programa do Windows\n'
    cat "$tmp_dir/host-texts.md"
} > "$tmp_dir/notices.md"

# One final newline, no trailing blank lines.
awk '{ line[NR] = $0 } NF { last = NR } END { for (i = 1; i <= last; i++) print line[i] }' \
    "$tmp_dir/notices.md" > "$root/THIRD_PARTY_NOTICES.md"

host_count=$(awk 'END { print NR }' "$tmp_dir/host.tsv")
app_count=$(awk 'END { print NR }' "$tmp_dir/app.tsv")
echo "generate-notices: THIRD_PARTY_NOTICES.md atualizado ($host_count no Windows, $app_count no app)"

permissive='(Apache-2\.0|MIT|ISC|BSD-[23]-Clause|BSD License)'
review=$(cut -f 3 "$tmp_dir/host.tsv" "$tmp_dir/app.tsv" | sort | uniq -c |
    grep -vE "^ *[0-9]+ $permissive(, $permissive)*\$" || true)
if [ -n "$review" ]; then
    printf 'generate-notices: licenças para decisão do mantenedor antes de publicar:\n%s\n' "$review" >&2
fi
