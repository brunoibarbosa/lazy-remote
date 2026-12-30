#!/bin/sh
# Builds the files of a version from the current commit and puts them in dist/: the app, signed with the key of the
# maintainer; the Windows program, in a ZIP with the licence and the third party notice; and the SHA-256 of the two
# (docs/architecture/adr/ADR-0017-release-distribution.md).
#
#   sh scripts/package-release.sh <key file>
#
# Run it on Windows (Git Bash). Needs Go, JDK 17 (JAVA_HOME) and the Android SDK (ANDROID_HOME). It asks for the
# password of the key once; when the standard input is not a terminal, it reads one line from it. The password only
# goes on to the Java tools through their standard input: a command line, the environment and a file can be read by
# others.
set -eu

# The SHA-256 fingerprint of the certificate of the key, as keytool shows it. It is public, it goes inside every APK.
# Android only installs an update signed by the same certificate, so a version signed by another key would never
# install over the app.
certificate=6C:D4:18:71:BA:99:1A:9D:3D:1B:97:A4:BB:64:A2:57:64:BC:23:E8:F0:8B:42:59:E9:C2:84:5F:C7:1D:7F:BB

fail() {
    printf 'package-release: %s\n' "$1" >&2
    exit 1
}

if [ "$#" -ne 1 ]; then
    echo "package-release: uso: sh scripts/package-release.sh <arquivo da chave>" >&2
    exit 2
fi
key=$1
[ -f "$key" ] || fail "não há arquivo de chave em $key: passe o caminho do arquivo"
case $key in
    /* | \\* | [A-Za-z]:*) ;;
    *) key=$PWD/$key ;;
esac

cd "$(dirname "$0")/.."

# The app is built with the JDK 17: Gradle 8.11.1, the one of the project, does not run on the newest JDKs.
jdk_help="aponte JAVA_HOME para um JDK 17 e rode de novo"
[ -n "${JAVA_HOME:-}" ] || fail "JAVA_HOME não está definida: $jdk_help"
for tool in java jar keytool; do
    [ -x "$JAVA_HOME/bin/$tool" ] || fail "não há um JDK em $JAVA_HOME (falta bin/$tool): $jdk_help"
done
java_version=$("$JAVA_HOME/bin/java" -version 2>&1) || fail "o java de $JAVA_HOME não rodou: $jdk_help"
case $java_version in
    *'version "17.'* | *'version "17"'*) ;;
    *) fail "JAVA_HOME ($JAVA_HOME) não é um JDK 17: $jdk_help" ;;
esac

sdk_help="aponte ANDROID_HOME para o Android SDK, com o Build-Tools instalado, e rode de novo"
[ -n "${ANDROID_HOME:-}" ] || fail "ANDROID_HOME não está definida: $sdk_help"
build_tools=$(
    for jar in "$ANDROID_HOME"/build-tools/*/lib/apksigner.jar; do
        [ -f "$jar" ] || continue
        jar=${jar%/lib/apksigner.jar}
        printf '%s\n' "${jar##*/}"
    done | sort -t . -k 1,1n -k 2,2n -k 3,3n | tail -n 1
)
[ -n "$build_tools" ] || fail "não há apksigner em $ANDROID_HOME/build-tools: $sdk_help"
apksigner=$ANDROID_HOME/build-tools/$build_tools/lib/apksigner.jar

command -v go > /dev/null || fail "o go não está no PATH: instale o Go ou ajuste o PATH e rode de novo"

# Untracked files are asked for by name: a setting of Git can hide them, and Go would still compile them.
changes=$(git status --porcelain --untracked-files=normal) || fail "o git status falhou: veja o erro acima"
[ -z "$changes" ] || fail "há mudanças sem commit, e uma versão sai de um commit: faça o commit ou guarde-as
$changes"
commit=$(git rev-parse --short HEAD) || fail "sem o commit atual: veja o erro acima"

# The number of the version is written in three places, and each one must give exactly one.
number='[0-9][0-9]*\.[0-9][0-9]*\.[0-9][0-9]*'
app_version=$(sed -n "s/^ *versionName = \"\($number\)\"\$/\1/p" android-app/app/build.gradle.kts)
host_version=$(sed -n "s/^const programVersion = \"\($number\)\"\$/\1/p" host-windows/internal/icon/syso/syso.go)
# The first heading with a number is the newest version: [Unreleased] stays above it.
log_version=$(sed -n "/^## \[[0-9]/{s/^## \[\($number\)\].*/\1/p;q;}" CHANGELOG.md)

listed() { # $1 = the values found in one place
    printf '%s' "${1:-nenhuma}" | tr '\n' ' '
}

if [ -z "$app_version" ] || [ "$(printf '%s\n' "$app_version" | wc -l)" -ne 1 ] ||
    [ "$host_version" != "$app_version" ] || [ "$log_version" != "$app_version" ]; then
    fail "a versão não é a mesma nos três lugares: acerte-os, faça o commit e rode de novo
  versionName em android-app/app/build.gradle.kts: $(listed "$app_version")
  programVersion em host-windows/internal/icon/syso/syso.go: $(listed "$host_version")
  primeira versão do CHANGELOG.md: $(listed "$log_version")"
fi
version=$app_version
apk_name=LazyRemote-$version.apk
zip_name=LazyRemote-$version-windows.zip
sums_name=SHA256SUMS.txt

tmp_dir=
echo_off=
cleanup() {
    [ -z "$echo_off" ] || stty echo
    [ -z "$tmp_dir" ] || rm -rf "$tmp_dir"
}
trap cleanup 0
trap 'exit 130' HUP INT TERM

# A trace of the shell (sh -x) would show the password, and one inherited from the environment under this name would
# stay exported to every program started from here.
set +x
unset key_password
if [ -t 0 ]; then
    echo_off=1
    stty -echo || fail "não foi possível esconder a digitação no terminal"
    printf 'Senha da chave: ' >&2
    IFS= read -r key_password || fail "a senha não foi lida: rode de novo"
    stty echo || fail "não foi possível voltar a mostrar a digitação: feche o terminal"
    echo_off=
    echo >&2
else
    # A line without its end also counts.
    IFS= read -r key_password || [ -n "$key_password" ] ||
        fail "a senha da chave não veio pela entrada padrão: rode em um terminal ou envie a senha em uma linha"
    # A pipe of PowerShell ends its lines as Windows does, and Java drops that too.
    key_password=${key_password%"$(printf '\r')"}
fi
# keytool lists a key file without its password, with a warning only.
[ -n "$key_password" ] || fail "a senha está vazia: rode de novo e digite a senha da chave"

# In dist/, so that at the end each file only changes its name, with no copy that could stop halfway.
mkdir -p dist && tmp_dir=$(mktemp -d "$PWD/dist/.new.XXXXXX") && mkdir "$tmp_dir/zip" "$tmp_dir/out" ||
    fail "não foi possível criar a pasta temporária em dist/: veja o erro acima"

# The encoding keeps the accents of what keytool says readable in Git Bash.
listing=$(printf '%s\n' "$key_password" |
    "$JAVA_HOME/bin/keytool" -J-Dfile.encoding=UTF-8 -list -keystore "$key" 2>&1) ||
    fail "o keytool não abriu $key: confira a senha e o arquivo e rode de novo
$listing"
# The text of keytool follows the language of the system: the fingerprint is found by its shape.
fingerprint=$(printf '%s\n' "$listing" | grep -oE '([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}') ||
    fail "nenhum certificado em $key: use o arquivo da chave das versões
$listing"
[ "$(printf '%s\n' "$fingerprint" | wc -l)" -eq 1 ] ||
    fail "há mais de uma chave em $key: use um arquivo só com a chave das versões"

bare() { # $1 = fingerprint, with or without colons; prints it as apksigner does
    printf '%s' "$1" | tr -d ':' | tr 'A-F' 'a-f'
}

[ -n "$certificate" ] || fail "nenhum certificado está registrado. Se esta é a chave das versões, ponha a impressão \
digital abaixo em certificate=, no começo de scripts/package-release.sh, faça o commit e rode de novo
$fingerprint"
[ "$(bare "$fingerprint")" = "$(bare "$certificate")" ] || fail "o certificado desta chave não é o registrado, e um \
app assinado por ela não instalaria por cima do que já existe: use a chave das versões
  desta chave: $fingerprint
  registrado:  $certificate"

echo "package-release: compilando o programa do Windows"
(
    cd host-windows
    CGO_ENABLED=0 GOOS=windows GOARCH=amd64 go build -tags production -trimpath -ldflags "-s -w -H windowsgui" \
        -o "$tmp_dir/zip/LazyRemote.exe" ./cmd/lazyremote-host
) || fail "o build do programa do Windows falhou: veja o erro acima"

# The notice must be of this program: what Go says is inside it has to be in the table of the Windows program, in the
# same version. Each step writes its own file: in a pipeline only the last command can fail the script.
go version -m "$tmp_dir/zip/LazyRemote.exe" > "$tmp_dir/build-info.txt" ||
    fail "o go não leu o programa compilado: veja o erro acima"
tab=$(printf '\t')
awk -F "$tab" -v OFS="$tab" '
    NR == 1 { sub(/.*: go/, ""); print "Go (runtime e biblioteca padrão)", $0 }
    $2 == "dep" { print $3, $4 }' "$tmp_dir/build-info.txt" > "$tmp_dir/inside.tsv"
[ -s "$tmp_dir/inside.tsv" ] || fail "o go não disse o que há no programa compilado"
awk -F '|' -v OFS="$tab" '
    /^## / { windows = ($0 == "## Programa do Windows") }
    windows && /^\| `/ { gsub(/^ *`|` *$/, "", $2); gsub(/ /, "", $3); print $2, $3 }' \
    THIRD_PARTY_NOTICES.md > "$tmp_dir/noticed.tsv" || fail "não foi possível ler o THIRD_PARTY_NOTICES.md"
# A row names a module or a package inside it.
missing=$(awk -F "$tab" '
    FILENAME == ARGV[1] { name[++rows] = $1; version[rows] = $2; next }
    {
        for (i = 1; i <= rows; i++)
            if (version[i] == $2 && (name[i] == $1 || index(name[i], $1 "/") == 1)) next
        print "  " $1 " " $2
    }' "$tmp_dir/noticed.tsv" "$tmp_dir/inside.tsv") || fail "não foi possível conferir o THIRD_PARTY_NOTICES.md"
[ -z "$missing" ] || fail "o THIRD_PARTY_NOTICES.md não é o deste programa: rode sh scripts/generate-notices.sh, faça \
o commit e rode de novo. Falta nele:
$missing"

echo "package-release: compilando o app"
apk=android-app/app/build/outputs/apk/release/app-release-unsigned.apk
# Without this, a build that wrote nothing would pass on the APK of an earlier one.
rm -f "$apk" || fail "não foi possível apagar $apk: feche o que estiver usando o arquivo e rode de novo"
(
    cd android-app
    ./gradlew --console=plain --quiet :app:assembleRelease < /dev/null
) || fail "o build do app falhou: veja a saída do Gradle acima"
[ -f "$apk" ] || fail "o Gradle terminou sem gerar $apk"

{ cp LICENSE "$tmp_dir/zip/LICENSE.txt" && cp THIRD_PARTY_NOTICES.md "$tmp_dir/zip/THIRD_PARTY_NOTICES.txt"; } ||
    fail "não foi possível copiar a licença e o aviso para o ZIP: veja o erro acima"
"$JAVA_HOME/bin/jar" --create --no-manifest --file "$tmp_dir/out/$zip_name" -C "$tmp_dir/zip" . ||
    fail "o jar não gerou o ZIP: veja o erro acima"

# On the standard output, apksigner only asks for the password, in English; its errors go to the other one.
printf '%s\n' "$key_password" | "$JAVA_HOME/bin/java" -jar "$apksigner" sign --ks "$key" --ks-pass stdin \
    --v4-signing-enabled false --in "$apk" --out "$tmp_dir/out/$apk_name" > /dev/null ||
    fail "a assinatura do app falhou: veja o erro acima. A senha da chave precisa ser a mesma do arquivo"
unset key_password
report=$("$JAVA_HOME/bin/java" -jar "$apksigner" verify --print-certs "$tmp_dir/out/$apk_name") ||
    fail "o APK assinado não passou na conferência do apksigner: veja o erro acima"
# Java ends its lines as Windows does.
signed=$(printf '%s\n' "$report" | tr -d '\r' | sed -n 's/^.*certificate SHA-256 digest: //p')
[ "$signed" = "$(bare "$certificate")" ] || fail "o APK não saiu assinado pelo certificado registrado:
$report"

(cd "$tmp_dir/out" && sha256sum "$apk_name" "$zip_name" > "$sums_name") || fail "não foi possível calcular os hashes"

# The list of hashes leaves first and comes back last: without it, dist/ is from a run that stopped on the way.
rm -f "dist/$sums_name" || fail "não foi possível apagar dist/$sums_name: feche o que estiver usando o arquivo"
for name in "$apk_name" "$zip_name" "$sums_name"; do
    mv -f "$tmp_dir/out/$name" "dist/$name" ||
        fail "não foi possível gravar dist/$name: feche o que estiver usando o arquivo e rode de novo"
done

printf 'package-release: versão %s, do commit %s, em dist/:\n' "$version" "$commit"
for name in "$apk_name" "$zip_name" "$sums_name"; do
    size=$(wc -c < "dist/$name")
    printf '  %s (%d bytes)\n' "$name" "$size"
done
