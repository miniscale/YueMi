#!/usr/bin/env bash
set -eu
repo=$(cd "$(dirname "$0")/.." && pwd)
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p "$tmp/bin"
cat > "$tmp/bin/curl" <<'MOCK'
#!/usr/bin/env bash
out=; url=; head=false
while (($#)); do
 case "$1" in
 -o|--output) out=$2; shift 2;;
 -w|--write-out) shift 2;;
 -I|--head) head=true; shift;;
 http*) url=$1; shift;;
 *) shift;;
 esac
done
case "$url" in
 *fetch_releases*)
  [[ $CASE != version_connection ]] || exit 7
  [[ $CASE != version_http ]] || exit 22
  value='[{"version":"140.0.1.2"}]'
  [[ $CASE != version_invalid ]] || value='oops'
  printf '%s' "$value" > "$out";;
 *cronet_api.jar)
  [[ $CASE != jar_connection ]] || exit 7
  if [[ $CASE == jar_404 ]]; then printf 404; exit 0; fi
  if [[ $CASE == jar_500 ]]; then printf 500; exit 0; fi
  if [[ -n $out && $out != /dev/null ]]; then
   if [[ $CASE == jar_html ]]; then printf '<html>error</html>' > "$out"; else cp "$FIXTURE_JAR" "$out"; fi
  fi
  printf 200;;
 *golden.cfg)
  [[ $CASE != rules_connection ]] || exit 7
  [[ $CASE != rules_http ]] || exit 22
  case "$CASE" in
  rules_empty) : > "$out";;
  rules_html) printf '<html>error</html>\n' > "$out";;
  *) printf '%s\n' '-keep class org.chromium.net.** { *; }' > "$out";;
  esac;;
 *) exit 9;;
esac
MOCK
cat > "$tmp/bin/jq" <<'MOCK'
#!/usr/bin/env bash
# 离线替身只接收有效的固定 release；非法 JSON 必须失败。
if [[ -n ${*: -1} && -f ${*: -1} ]]; then data=$(cat "${*: -1}"); else data=$(cat); fi
[[ $data == '[{"version":"140.0.1.2"}]' ]] || exit 1
printf '140.0.1.2\n'
MOCK
chmod +x "$tmp/bin/curl" "$tmp/bin/jq"
"${CRONET_PYTHON:-python3}" -c 'import sys, zipfile; z = zipfile.ZipFile(sys.argv[1], "w"); z.writestr("org/chromium/net/CronetEngine.class", b"fixture"); z.close()' "$(cygpath -m "$tmp/api.jar" 2>/dev/null || printf '%s' "$tmp/api.jar")"
export FIXTURE_JAR="$tmp/api.jar"
for scenario in rules_empty rules_html rules_connection rules_http version_connection version_http version_invalid jar_connection jar_404 jar_500 jar_html success; do
 work="$tmp/$scenario"
 mkdir -p "$work/app/src/main/assets/web/help/md"
 printf 'CronetVersion=130.0.0.1\nCronetMainVersion=130.0.0.0\n' > "$work/gradle.properties"
 printf 'old rules\n' > "$work/app/cronet-proguard-rules.pro"
 printf '## cronet版本: 130.0.0.1\n' > "$work/app/src/main/assets/web/help/md/updateLog.md"
 cp "$work/gradle.properties" "$work/original.properties"
 cp "$work/app/src/main/assets/web/help/md/updateLog.md" "$work/original.log"
 : > "$work/env"
 if CASE=$scenario PATH="$tmp/bin:$PATH" GITHUB_WORKSPACE="$work" GITHUB_ENV="$work/env" bash "$repo/.github/scripts/cronet.sh" Stable 1 > "$work/output" 2>&1; then result=0; else result=$?; fi
 if [[ $scenario == success ]]; then
  [[ $result == 0 ]]
  grep -q '^cronet=ok$' "$work/env"
  grep -q '^CronetVersion=140.0.1.2$' "$work/gradle.properties"
  grep -q '^-keep ' "$work/app/cronet-proguard-rules.pro"
 else
  if [[ $result == 0 ]]; then echo "FAIL $scenario: expected nonzero"; exit 1; fi
  cmp "$work/original.properties" "$work/gradle.properties"
  cmp "$work/original.log" "$work/app/src/main/assets/web/help/md/updateLog.md"
  [[ $(cat "$work/app/cronet-proguard-rules.pro") == 'old rules' ]]
  ! grep -q '^cronet=ok$' "$work/env"
 fi
 ! compgen -G "$work/.cronet-update.*" >/dev/null
 echo "PASS $scenario"
done
