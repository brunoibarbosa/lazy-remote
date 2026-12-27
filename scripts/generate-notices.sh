#!/bin/sh
# Generates THIRD_PARTY_NOTICES.md from the dependencies shipped with the product: the ones compiled
# into the host executable (go-licenses, plus the code those libraries copy from other projects, listed in
# host_copies) and the ones packed in the app's release build (Gradle). The app part, with the licence
# texts, also goes into the app, where the licences screen shows it.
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

# Code copied from other projects into the libraries of the executable. go-licenses reads modules and their
# licence files, so it misses most of it. One line per copy: library that carries it | project it comes from
# | licence | its text in third-party/ | address of the project | where it is in the library.
host_copies() {
    cat <<COPIES
github.com/wailsapp/wails/v3|go-common-file-dialog|MIT|go-common-file-dialog-MIT.txt|\
https://github.com/harry1453/go-common-file-dialog|internal/go-common-file-dialog
github.com/wailsapp/wails/v3|go-webview2|MIT|go-webview2-MIT.txt|\
https://github.com/jchv/go-webview2|internal/webview2/pkg/edge e internal/webview2/internal/w32
github.com/wailsapp/wails/v3|OpenWebView2Loader|ISC|webviewloader-ISC.txt|\
https://github.com/jchv/OpenWebView2Loader|internal/webview2/webviewloader, reescrito em Go
github.com/wailsapp/wails/v3|go-ole|MIT|go-ole-MIT.txt|\
https://github.com/go-ole/go-ole|pkg/w32/guid.go e internal/webview2/pkg/edge/guid.go
github.com/wailsapp/wails/v3|ringqueue|MIT|ringqueue-MIT.txt|\
https://github.com/erikdubbelboer/ringqueue|internal/assetserver/ringqueue.go
github.com/wailsapp/wails/v3|atotto/clipboard|BSD-3-Clause|clipboard-BSD-3-Clause.txt|\
https://github.com/atotto/clipboard|pkg/w32/clipboard.go
github.com/wailsapp/wails/v3|w32|BSD-3-Clause|w32-BSD-3-Clause.txt|\
https://github.com/AllenDang/w32|pkg/w32
github.com/wailsapp/wails/v3|winc|MIT|winc-MIT.txt|\
https://github.com/tadvi/winc|pkg/w32
github.com/wailsapp/wails/v3|win32-custom-menubar-aero-theme|MIT|win32-custom-menubar-aero-theme-MIT.txt|\
https://github.com/adzm/win32-custom-menubar-aero-theme|estruturas do menu em pkg/w32/menubar.go
github.com/wailsapp/wails/v3|Chromium|BSD-3-Clause|chromium-BSD-3-Clause.txt|\
https://github.com/chromium/chromium|posição das telas em pkg/application/screenmanager.go
github.com/wailsapp/wails/v3|Electron|MIT|electron-MIT.txt|\
https://github.com/electron/electron|papéis dos menus em pkg/application/roles.go
github.com/wailsapp/wails/v3|nanoid|MIT|nanoid-MIT.txt|\
https://github.com/ai/nanoid|JavaScript embutido, em internal/assetserver/bundledassets
github.com/wailsapp/wails/v3|is-callable|MIT|is-callable-MIT.txt|\
https://github.com/inspect-js/is-callable|JavaScript embutido, em internal/assetserver/bundledassets
github.com/wailsapp/wails/v3|HTMX|BSD-2-Clause|htmx-BSD-2-Clause.txt|\
https://github.com/bigskysoftware/htmx|JavaScript embutido, em internal/assetserver/bundledassets
git.sr.ht/~jackmordaunt/go-toast/v2|go-toast/toast|MIT|go-toast-MIT.txt|\
https://github.com/go-toast/toast|modelos do aviso, em tmpl
github.com/gen2brain/jpegn|NanoJPEG|MIT|nanojpeg-MIT.txt|\
https://svn.emphy.de/nanojpeg/trunk/nanojpeg/nanojpeg.c|\
idct_noasm.go, upsample_noasm.go, rgba_noasm.go e as versões em assembly
github.com/gen2brain/jpegn|jpegli|BSD-3-Clause|jpegli-BSD-3-Clause.txt|\
https://github.com/google/jpegli|adaptive.go e adaptive_tables.go
github.com/gen2brain/jpegn|libjpeg|IJG|libjpeg-IJG.txt|\
https://www.ijg.org|transformada de fdct_noasm.go e fdct_amd64.s
COPIES
}

# The copies above were read in these versions. With another one the script stops: a copy added by it would
# go into the executable without its notice.
checked_version() { # $1 = library
    case $1 in
        github.com/wailsapp/wails/v3) echo v3.2.0 ;;
        git.sr.ht/~jackmordaunt/go-toast/v2) echo v2.0.3 ;;
        github.com/gen2brain/jpegn) echo v0.7.2 ;;
    esac
}

copy_note() { # $1 = project; prints the sentence its licence asks the documentation to carry, when it has one
    case $1 in
        libjpeg) echo 'This software is based in part on the work of the Independent JPEG Group.' ;;
    esac
}

tmp_dir=$(mktemp -d)
host_pid=
app_pid=
trap 'rm -rf "$tmp_dir"' 0
trap 'kill $host_pid $app_pid 2>/dev/null; exit 1' HUP INT TERM

tab=$(printf '\t')

# Stops before the slow reports: a copy without its text, or a library whose copies were not read.
host_copies > "$tmp_dir/copies.list"
last_module=
while IFS='|' read -r module project _ file _ _; do
    [ -s "third-party/$file" ] || fail "sem o texto da licença de $project em third-party/$file"
    [ "$module" != "$last_module" ] || continue
    last_module=$module
    version=$(cd host-windows && go list -m -f '{{.Version}}' "$module" < /dev/null) ||
        fail "sem a versão de $module no go.mod: confira host_copies"
    checked=$(checked_version "$module")
    [ "$version" = "$checked" ] || fail "$module está em $version, e o código que ele copia foi conferido em \
$checked: confira o que essa versão traz de outros projetos, atualize host_copies e third-party/ e só então \
checked_version"
done < "$tmp_dir/copies.list"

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
# The report reads the program as it is built. It finds the licence files of two of the copies in Wails by
# itself; they are left to host_copies, which names the project each one comes from.
wails=github.com/wailsapp/wails/v3
(
    cd host-windows
    GOFLAGS="${GOFLAGS:-} -tags=production" go run github.com/google/go-licenses/v2@v2.0.1 \
        report ./cmd/lazyremote-host --ignore lazy-remote \
        --ignore "$wails/internal/go-common-file-dialog" --ignore "$wails/internal/webview2/webviewloader" \
        --template "$tmp_dir/host.tpl"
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

# go-toast is offered as "Unlicense OR MIT", at the choice of who uses it: the product takes it under MIT.
# go-licenses reports each of the two, with the same file, so only one row and one text stay.
toast=git.sr.ht/~jackmordaunt/go-toast/v2
awk -F "$tab" -v OFS="$tab" -v toast="$toast" '
    $1 == toast && ($3 == "MIT" || $3 == "Unlicense") { if (seen++) next; $3 = "MIT" }
    { print }' "$tmp_dir/host-modules.tsv" > "$tmp_dir/host-chosen.tsv"
awk -v toast="$toast" '
    /^### / { ours = index($0, "### " toast " ") == 1; skip = ours && seen++ }
    skip { next }
    { print }
    /^### / && ours {
        print "\nOferecido sob Unlicense OR MIT, à escolha de quem usa: o Lazy Remote o usa sob a licença MIT."
    }' "$tmp_dir/host-licences.md" > "$tmp_dir/host-chosen.md"

# The copied code joins the table as the library that carries it, with the project in the name.
: > "$tmp_dir/copies.tsv"
: > "$tmp_dir/copies.md"
while IFS='|' read -r module project licence file url where; do
    version=$(checked_version "$module")
    printf '%s (código de %s)\t%s\t%s\t%s\n' "$module" "$project" "$version" "$licence" "$url" >> "$tmp_dir/copies.tsv"
    note=$(copy_note "$project")
    {
        printf '\n### %s %s (código de %s)\n\n' "$module" "$version" "$project"
        printf 'Projeto de origem: <%s>.\nNa biblioteca: %s.\n\n' "$url" "$where"
        [ -z "$note" ] || printf '%s\n\n' "$note"
        printf '```text\n'
        # A licence file may leave its last line open, and awk ends it: the fence needs a line of its own.
        awk '{ sub(/\r$/, ""); print }' "third-party/$file"
        printf '```\n'
    } >> "$tmp_dir/copies.md"
done < "$tmp_dir/copies.list"

# The Go runtime and standard library are part of the executable, but go-licenses skips them.
go_root=$(cd host-windows && go env GOROOT)
go_version=$(cd host-windows && go env GOVERSION)
go_version=${go_version#go}
[ -s "$go_root/LICENSE" ] || fail "sem o texto da licença do Go em $go_root"
{
    printf 'Go (runtime e biblioteca padrão)\t%s\tBSD-3-Clause\thttps://go.dev/LICENSE\n' "$go_version"
    cat "$tmp_dir/host-chosen.tsv" "$tmp_dir/copies.tsv"
} > "$tmp_dir/host-unsorted.tsv"
# Byte order puts each library right before the code it copies.
LC_ALL=C sort -f "$tmp_dir/host-unsorted.tsv" > "$tmp_dir/host.tsv"
{
    printf '\n### Go %s\n\n```text\n' "$go_version"
    tr -d '\r' < "$go_root/LICENSE"
    printf '```\n'
    cat "$tmp_dir/host-chosen.md" "$tmp_dir/copies.md"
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

# The official text of each open source licence of the app is in third-party/. A component with its own terms
# only gives their address: its licence has to print "terms" here, and today there is none. A licence missing
# here stops the script, so no text is ever left out.
# The NOTICE file of a component, which Apache-2.0 asks to carry along (section 4, d), is in third-party/
# too, copied from the project's repository: its JAR doesn't bring it.
app_licence() { # $1 = component, $2 = licence; prints "terms" or the text file and its title
    case $2 in
        Apache-2.0) printf 'third-party/Apache-2.0.txt\tApache License 2.0' ;;
        'BSD License')
            # BSD texts name their authors, so each component needs its own.
            case $1 in
                androidx.camera:camera-core) printf 'third-party/libyuv-BSD-3-Clause.txt\tBSD License (libyuv)' ;;
            esac
            ;;
    esac
}

app_notice() { # $1 = component; prints the NOTICE file and its title, when it has one
    case $1 in
        com.google.zxing:core) printf 'third-party/zxing-NOTICE.txt\tNOTICE (ZXing)' ;;
    esac
}

: > "$tmp_dir/app-components.txt"
: > "$tmp_dir/app-licences.tsv"
while IFS="$tab" read -r name version licence url; do
    terms=
    rest=$licence
    while [ -n "$rest" ]; do
        case $rest in
            *', '*) one=${rest%%, *} rest=${rest#*, } ;;
            *) one=$rest rest= ;;
        esac
        text=$(app_licence "$name" "$one")
        case $text in
            '') fail "sem o texto da licença \"$one\" de $name em third-party/" ;;
            terms)
                [ -n "$url" ] || fail "sem o endereço dos termos de $name"
                terms=$url
                ;;
            *) printf '%s\t%s\n' "$one" "$text" >> "$tmp_dir/app-licences.tsv" ;;
        esac
    done
    printf '@component\t%s\t%s\t%s\t%s\n' "$name" "$version" "$licence" "$terms" >> "$tmp_dir/app-components.txt"
    notice=$(app_notice "$name")
    [ -z "$notice" ] || printf 'NOTICE\t%s\n' "$notice" >> "$tmp_dir/app-licences.tsv"
done < "$tmp_dir/app.tsv"
sort -u "$tmp_dir/app-licences.tsv" > "$tmp_dir/app-texts.tsv"

app_out="$root/android-app/app/src/main/res/raw/third_party_licenses.txt"
{
    cat "$tmp_dir/app-components.txt"
    while IFS="$tab" read -r licence file title; do
        printf '@text\t%s\t%s\n' "$licence" "$title"
        tr -d '\r' < "$file"
    done < "$tmp_dir/app-texts.tsv"
} > "$tmp_dir/app-licences.txt"

# The licences reproduced in this notice for the app.
reproduced=$(cut -f 1 "$tmp_dir/app-texts.tsv" | tr '\n' '|')

table() {
    printf '| Componente | Versão | Licença |\n|---|---|---|\n'
    awk -F "$tab" '{ printf "| `%s` | %s | %s |\n", $1, $2, $3 }' "$1"
}

summary() {
    printf '| Licença | Windows | App | Texto |\n|---|---|---|---|\n'
    awk -F "$tab" -v reproduced="|$reproduced" '
        { total[$3]++; count[$3, FILENAME ~ /host\.tsv$/]++; if (!($3 in url)) url[$3] = $4 }
        END {
            for (licence in total) {
                links = url[licence]
                gsub(/, */, ">, <", links)
                parts = split(licence, part, ", ")
                all = 1
                for (i = 1; i <= parts; i++) if (!index(reproduced, "|" part[i] "|")) all = 0
                text = count[licence, 1] || all ? "Reproduzido abaixo" : "<" links ">"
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
    printf '## Textos das licenças do aplicativo Android\n'
    while IFS="$tab" read -r licence file title; do
        printf '\n### %s\n\n```text\n' "$title"
        tr -d '\r' < "$file"
        printf '```\n'
    done < "$tmp_dir/app-texts.tsv"
} > "$tmp_dir/notices.md"

# The screen in the app must list what this notice lists, and give the text or the terms of each licence.
awk '/^## Aplicativo Android$/ { inside = 1; next } /^## / { inside = 0 } inside && /^\| `/' "$tmp_dir/notices.md" |
    sed -e 's/^| `//' -e 's/` | /\t/' -e 's/ | /\t/' -e 's/ |$//' > "$tmp_dir/notice-app.tsv"
grep "^@component$tab" "$tmp_dir/app-licences.txt" | cut -f 2-4 > "$tmp_dir/screen-app.tsv"
cmp -s "$tmp_dir/notice-app.tsv" "$tmp_dir/screen-app.tsv" ||
    fail "a lista do aplicativo difere da parte do app no aviso"
uncovered=$(awk -F "$tab" '
    $1 == "@text" { text[$2] = 1; next }
    $1 == "@component" { components[++n] = $0 }
    END {
        for (c = 1; c <= n; c++) {
            split(components[c], field, "\t")
            parts = split(field[4], part, ", ")
            for (i = 1; i <= parts; i++) if (!(part[i] in text) && field[5] == "") print field[2] ": " part[i]
        }
    }' "$tmp_dir/app-licences.txt")
[ -z "$uncovered" ] || fail "licenças sem texto nem termos: $uncovered"
mkdir -p "$(dirname "$app_out")"
cp "$tmp_dir/app-licences.txt" "$app_out"

# One final newline, no trailing blank lines.
awk '{ line[NR] = $0 } NF { last = NR } END { for (i = 1; i <= last; i++) print line[i] }' \
    "$tmp_dir/notices.md" > "$root/THIRD_PARTY_NOTICES.md"

host_count=$(awk 'END { print NR }' "$tmp_dir/host.tsv")
app_count=$(awk 'END { print NR }' "$tmp_dir/app.tsv")
counts="$host_count no Windows, $app_count no app"
echo "generate-notices: THIRD_PARTY_NOTICES.md e licenças do app atualizados ($counts)"

permissive='(Apache-2\.0|MIT|ISC|BSD-[23]-Clause|BSD License)'
review=$(cut -f 3 "$tmp_dir/host.tsv" "$tmp_dir/app.tsv" | sort | uniq -c |
    grep -vE "^ *[0-9]+ $permissive(, $permissive)*\$" || true)
if [ -n "$review" ]; then
    printf 'generate-notices: licenças para decisão do mantenedor antes de publicar:\n%s\n' "$review" >&2
fi
